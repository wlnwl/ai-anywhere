package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.BitSet;

/** Reads only the main story defined by the Word 97–2003 FIB and piece table (MS-DOC §2.4.1). */
final class LocalAgentLegacyWord {
    private static IOException invalid() { return new IOException("Word 文件结构无效，请在 Word 中另存为 .docx。"); }

    static String read(byte[] bytes) throws IOException {
        CompoundFile container = new CompoundFile(bytes);
        byte[] word = container.stream("WordDocument");
        if (u16(word, 0) != 0xa5ec || u16(word, 2) < 0xc1)
            throw new IOException("请选择 Word 97–2003 文档，或另存为 .docx。");
        int flags = u16(word, 10);
        if ((flags & 0x8100) != 0) throw new IOException("Word 文件已加密，请提供未加密的副本。");
        byte[] table = container.stream((flags & 0x0200) != 0 ? "1Table" : "0Table");

        int longCountAt = 34 + 2 * u16(word, 32);
        int longCount = u16(word, longCountAt);
        int pairsAt = longCountAt + 2 + 4 * longCount;
        if (longCount < 4 || u16(word, pairsAt) <= 33) throw invalid();
        int textLength = i32(word, longCountAt + 2 + 12);
        if (textLength < 0) throw invalid();
        // The mandatory trailing paragraph mark is removed before returning.
        if (textLength > LocalAgentDocument.MAX_CHARS + 1)
            throw new IOException("附件正文超过 32000 个字符，请分成较小的文件。");
        int clxField = pairsAt + 2 + 8 * 33;
        int start = i32(word, clxField), length = i32(word, clxField + 4);
        bounds(table, start, length);
        int end = start + length;
        while (start < end && table[start] == 1) { // Prc (character formatting), followed by Pcdt.
            int size = u16(table, start + 1);
            if (size > end - start - 3) throw invalid();
            start += 3 + size;
        }
        if (end - start < 9 || table[start] != 2) throw invalid();
        int plcSize = i32(table, start + 1);
        if (plcSize != end - start - 5 || plcSize < 4 || (plcSize - 4) % 12 != 0) throw invalid();
        int pieces = (plcSize - 4) / 12, cps = start + 5;
        int pcd = cps + (pieces + 1) * 4;
        if (i32(table, cps) != 0 || i32(table, cps + pieces * 4) < textLength) throw invalid();
        StringBuilder text = new StringBuilder(textLength);
        int consumed = 0;
        for (int i = 0; i < pieces && consumed < textLength; i++) {
            int next = Math.min(textLength, i32(table, cps + (i+1)*4));
            if (next < consumed) throw invalid();
            int count = next - consumed;
            int encoded = i32(table, pcd + 8*i + 2);
            boolean singleByte = (encoded & 0x40000000) != 0;
            int offset = encoded & 0x3fffffff;
            if (singleByte) {
                offset /= 2;
                bounds(word, offset, count);
                for (int j = 0; j < count; j++) {
                    int value = word[offset + j] & 255;
                    text.append(value >= 0x80 && value < 0xa0 ? COMPRESSED[value - 0x80] : (char)value);
                }
            } else {
                bounds(word, offset, count * 2);
                text.append(new String(word, offset, count * 2, StandardCharsets.UTF_16LE));
            }
            consumed = next;
        }
        if (consumed != textLength) throw invalid();
        return displayedText(text);
    }

    // MS-DOC §2.9.73 maps these compressed text bytes to Unicode.
    private static final char[] COMPRESSED = ("\u0080\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008d\u008e\u008f"
            + "\u0090‘’“”•–—˜™š›œ\u009d\u009eŸ").toCharArray();

    private static String displayedText(StringBuilder story) throws IOException {
        StringBuilder out = new StringBuilder(story.length());
        ArrayDeque<Boolean> fields = new ArrayDeque<>();
        int hidden = 0;
        for (int i = 0; i < story.length(); i++) {
            char c = story.charAt(i);
            if (c == 0x13) { fields.push(true); hidden++; }  // Field instructions precede the displayed result.
            else if (c == 0x14 && !fields.isEmpty()) {
                if (fields.pop()) hidden--;
                fields.push(false);
            } else if (c == 0x15 && !fields.isEmpty()) {
                if (fields.pop()) hidden--;
            } else if (hidden == 0) {
                if (c == '\r' || c == 0x0b || c == '\f') out.append('\n');
                else if (c == '\t' || c == 7) out.append('\t');
                else if (!Character.isISOControl(c)) out.append(c);
            }
        }
        if (!fields.isEmpty()) throw invalid();
        return out.toString().trim();
    }

    private static void bounds(byte[] data, int offset, int size) throws IOException {
        if (offset < 0 || size < 0 || offset > data.length - size) throw invalid();
    }
    private static int u16(byte[] data, int offset) throws IOException {
        bounds(data, offset, 2);
        return (data[offset] & 255) | (data[offset+1] & 255) << 8;
    }
    private static int i32(byte[] data, int offset) throws IOException {
        bounds(data, offset, 4);
        return (data[offset] & 255) | (data[offset+1] & 255) << 8 | (data[offset+2] & 255) << 16 | data[offset+3] << 24;
    }

    /** Only root document streams can supply content. Embedded documents are separate storages. */
    private static final class CompoundFile {
        final byte[] file, directory, miniFat;
        final int sectorSize, sectors, entriesPerSector;
        final int[] fatSectors;
        byte[] miniStream;

        CompoundFile(byte[] file) throws IOException {
            this.file = file;
            if (i32(file, 0) != 0xe011cfd0 || i32(file, 4) != 0xe11ab1a1 || u16(file, 28) != 0xfffe) throw invalid();
            int version = u16(file, 26), shift = u16(file, 30);
            if (!((version == 3 && shift == 9) || (version == 4 && shift == 12)) || u16(file, 32) != 6
                    || i32(file, 56) != 4096) throw invalid();
            sectorSize = 1 << shift;
            sectors = file.length / sectorSize - 1;
            if (sectors < 1 || file.length % sectorSize != 0) throw invalid();
            entriesPerSector = sectorSize / 4;
            int fatCount = i32(file, 44);
            if (fatCount < (sectors + entriesPerSector - 1)/entriesPerSector || fatCount > sectors) throw invalid();
            fatSectors = new int[fatCount];
            int written = 0, difat = i32(file, 68), base = 76, slots = 109;
            BitSet seen = new BitSet(sectors);
            while (written < fatCount) {
                for (int i = 0; i < slots && written < fatCount; i++) {
                    int sector = i32(file, base + 4*i);
                    sectorOffset(sector);
                    if (seen.get(sector)) throw invalid();
                    seen.set(sector);
                    fatSectors[written++] = sector;
                }
                if (written < fatCount) {
                    base = sectorOffset(difat);
                    if (seen.get(difat)) throw invalid();
                    seen.set(difat);
                    slots = entriesPerSector - 1;
                    difat = i32(file, base + 4*slots);
                }
            }
            directory = chain(i32(file, 48), -1, false);
            if (directory.length < 128 || directory[66] != 5) throw invalid();
            int miniCount = i32(file, 64);
            if (miniCount < 0 || miniCount > sectors) throw invalid();
            miniFat = miniCount == 0 ? new byte[0] : chain(i32(file, 60), miniCount * sectorSize, false);
        }

        int sectorOffset(int id) throws IOException {
            if (id < 0 || id >= sectors) throw invalid();
            return (id + 1) * sectorSize;
        }

        byte[] chain(int id, int size, boolean mini) throws IOException {
            int block = mini ? 64 : sectorSize;
            byte[] source = mini ? miniStream : file;
            int max = mini ? source.length / block : sectors;
            if (size != -1 && (size < 0 || (long)size > (long)max * block)) throw invalid();
            ByteArrayOutputStream out = new ByteArrayOutputStream(size == -1 ? block : size);
            BitSet visited = new BitSet(max);
            while (id != -2) {
                if (id < 0 || id >= max || visited.get(id) || out.size() == size) throw invalid();
                visited.set(id);
                int count = size == -1 ? block : Math.min(block, size - out.size());
                out.write(source, mini ? id * block : sectorOffset(id), count);
                id = mini ? i32(miniFat, 4*id) : i32(file, sectorOffset(fatSectors[id/entriesPerSector]) + 4*(id%entriesPerSector));
            }
            if (size != -1 && out.size() != size) throw invalid();
            return out.toByteArray();
        }

        int streamSize(int entry) throws IOException {
            int size = i32(directory, entry + 120);
            if (i32(directory, entry + 124) != 0 || size < 0 || size > file.length) throw invalid();
            return size;
        }

        byte[] stream(String name) throws IOException {
            ArrayDeque<Integer> nodes = new ArrayDeque<>();
            nodes.push(i32(directory, 76)); // Root Entry's child, a tree of direct siblings.
            BitSet visited = new BitSet(directory.length/128);
            while (!nodes.isEmpty()) {
                int index = nodes.pop();
                if (index == -1) continue;
                if (index < 0 || index >= directory.length/128 || visited.get(index)) throw invalid();
                visited.set(index);
                int entry = index * 128, nameLength = u16(directory, entry + 64);
                if (nameLength < 2 || nameLength > 64 || nameLength % 2 != 0) throw invalid();
                if (directory[entry + 66] == 2
                        && name.equals(new String(directory, entry, nameLength - 2, StandardCharsets.UTF_16LE))) {
                    int size = streamSize(entry), start = i32(directory, entry + 116);
                    boolean mini = size < 4096;
                    if (mini && miniStream == null) miniStream = chain(i32(directory, 116), streamSize(0), false);
                    return chain(start, size, mini);
                }
                nodes.push(i32(directory, entry + 68));
                nodes.push(i32(directory, entry + 72));
            }
            throw invalid();
        }
    }
}
