package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class LocalAgentDocumentTest {
    private static int checks;
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    public static void main(String[] args) throws Exception {
        equal("车票 A42\n", read("a.txt", "车票 A42\n".getBytes(StandardCharsets.UTF_8)));
        equal("退票表", read("w.TXT", "退票表".getBytes(Charset.forName("GB18030"))));
        equal("预算", read("u.txt", "预算".getBytes(StandardCharsets.UTF_16)));
        equal("目录\t1", read("a.txt", "\ufeff目录\t1".getBytes(StandardCharsets.UTF_8)));
        rejected("a.txt", new byte[]{0, 0, 0});
        rejected("a.txt", new byte[]{(byte)0xff, (byte)0xfe, 0x20});
        rejected("empty.txt", new byte[0]);
        byte[] large = new byte[LocalAgentDocument.MAX_CHARS + 1];
        Arrays.fill(large, (byte)'x');
        rejected("a.txt", large);
        rejected("a.docx", new byte[LocalAgentDocument.MAX_BYTES + 1]);

        String xml = "<w:document xmlns:w='" + W + "'><w:body><w:p><w:r><w:t>表格</w:t></w:r>"
                + "<w:r><w:tab/><w:t>价值 &amp; 数量</w:t></w:r></w:p>"
                + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>47</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
                + "<w:del><w:r><w:delText>旧值</w:delText></w:r></w:del></w:body></w:document>";
        equal("表格\t价值 & 数量\n47", read("a.docx", archive(xml)));
        rejected("a.docx", archive("<broken"));
        rejected("a.docx", archive("<!DOCTYPE w:document [<!ENTITY x 'bad'>]>" + xml));
        rejected("a.docx", archive("<unrelated/>"));
        rejected("a.docx", new byte[]{1, 2, 3});

        String mixed = "合同金额 € 7880\r第二段 \u0013HYPERLINK private-target\u0014可见文字\u0015\r";
        equal("合同金额 € 7880\n第二段 可见文字", read("a.doc", legacy(mixed)));
        byte[] encrypted = legacy(mixed);
        encrypted[1024 + 11] |= 1;
        rejected("locked.doc", encrypted);
        byte[] invalid = legacy(mixed);
        ByteBuffer.wrap(invalid).order(ByteOrder.LITTLE_ENDIAN).putInt(512 * 10 + 4, 1);
        rejected("cycle.doc", invalid);
        rejected("a.doc", archive(xml));
        for (String realFile : args) {
            String content = read(realFile, Files.readAllBytes(Paths.get(realFile)));
            if (!content.contains("OAK-2741") || !content.contains("文档正文标识")) throw new AssertionError(content);
            checks++;
        }
        System.out.println("LocalAgentDocumentTest: " + checks + " assertions passed");
    }

    private static String read(String name, byte[] bytes) throws Exception {
        return LocalAgentDocument.read(new ByteArrayInputStream(bytes), name, "application/octet-stream");
    }

    private static void equal(String want, String actual) {
        if (!want.equals(actual)) throw new AssertionError("Expected " + want + ", got " + actual);
        checks++;
    }

    private static void rejected(String name, byte[] bytes) throws Exception {
        try { read(name, bytes); throw new AssertionError("accepted " + name); }
        catch (java.io.IOException expected) { checks++; }
    }

    private static byte[] archive(String xml) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    // A CFB v3 with its WordDocument in regular sectors and its 1Table in the root mini-stream.
    private static byte[] legacy(String text) {
        ByteBuffer data = ByteBuffer.allocate(13 * 512).order(ByteOrder.LITTLE_ENDIAN);
        data.putLong(0, 0xe11ab1a1e011cfd0L);
        data.putShort(26, (short)3).putShort(28, (short)0xfffe).putShort(30, (short)9).putShort(32, (short)6);
        data.putInt(44, 1).putInt(48, 0).putInt(56, 4096).putInt(60, 10).putInt(64, 1).putInt(68, -2);
        data.putInt(76, 9);
        for (int i = 1; i < 109; i++) data.putInt(76 + 4 * i, -1);
        directory(data, 512, "Root Entry", 5, 1, -1, 11, 64);
        directory(data, 512+128, "WordDocument", 2, -1, 2, 1, 4096);
        directory(data, 512+256, "1Table", 2, -1, -1, 0, 21);
        for (int i = 0; i < 128; i++) data.putInt(10*512 + 4*i, -1);
        for (int i = 1; i < 8; i++) data.putInt(10*512 + 4*i, i+1);
        for (int i : new int[]{0, 8, 10, 11}) data.putInt(10*512 + 4*i, -2);
        data.putInt(10*512 + 4*9, -3);
        data.putInt(11*512, -2);
        int word = 1024;
        data.putShort(word, (short)0xa5ec).putShort(word+2, (short)0xc1).putShort(word+10, (short)0x0200);
        data.putShort(word+32, (short)14).putShort(word+62, (short)22).putInt(word+76, text.length());
        data.putShort(word+152, (short)93).putInt(word+418, 0).putInt(word+422, 21);
        data.position(word+512);
        data.put(text.getBytes(StandardCharsets.UTF_16LE));
        int clx = 12*512;
        data.put(clx, (byte)2).putInt(clx+1, 16).putInt(clx+5, 0).putInt(clx+9, text.length()).putInt(clx+15, 512);
        return data.array();
    }

    private static void directory(ByteBuffer data, int pos, String name, int type, int child, int right, int start, int size) {
        byte[] encoded = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
        data.position(pos);
        data.put(encoded);
        data.putShort(pos+64, (short)encoded.length).put(pos+66, (byte)type).put(pos+67, (byte)1);
        data.putInt(pos+68, -1).putInt(pos+72, right).putInt(pos+76, child);
        data.putInt(pos+116, start).putInt(pos+120, size);
    }
}
