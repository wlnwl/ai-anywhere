package local.ai.anywhere;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.ext.DefaultHandler2;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.SAXParserFactory;

/** Extract the main text of one document explicitly selected for this turn. */
final class LocalAgentDocument {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_CHARS = 32_000;
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String TOO_LONG = "附件正文超过 32000 个字符，请分成较小的文件。";

    static String read(InputStream input, String filename, String mimeType) throws IOException {
        if (input == null) throw new IOException("无法打开所选文件。");
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        String mime = mimeType == null ? "" : mimeType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        byte[] bytes = readBytes(input, MAX_BYTES, "附件超过 8 MiB，请选择较小的文件。");
        String text;
        if (name.endsWith(".docx")) text = docx(bytes);
        else if (name.endsWith(".doc")) text = LocalAgentLegacyWord.read(bytes);
        else if (name.endsWith(".txt") || mime.equals("text/plain")) text = plainText(bytes);
        else if (mime.equals(DOCX)) text = docx(bytes);
        else if (mime.equals("application/msword")) text = LocalAgentLegacyWord.read(bytes);
        else throw new IOException("请选择 TXT 或 Word（.doc、.docx）文档。");
        if (text.length() > MAX_CHARS) throw new IOException(TOO_LONG);
        if (text.trim().isEmpty()) throw new IOException("文件里没有可发送的正文。");
        return text;
    }

    private static byte[] readBytes(InputStream input, int max, String message) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = input.read(chunk)) != -1) {
            if (n == 0) throw new IOException("文档提供方未能读取文件。");
            if (n > max - out.size()) throw new IOException(message);
            out.write(chunk, 0, n);
        }
        return out.toByteArray();
    }

    private static String plainText(byte[] bytes) throws IOException {
        Charset charset = StandardCharsets.UTF_8;
        int offset = 0;
        if (bytes.length >= 2 && bytes[0] == (byte)0xff && bytes[1] == (byte)0xfe) {
            charset = StandardCharsets.UTF_16LE; offset = 2;
        } else if (bytes.length >= 2 && bytes[0] == (byte)0xfe && bytes[1] == (byte)0xff) {
            charset = StandardCharsets.UTF_16BE; offset = 2;
        } else if (bytes.length >= 3 && bytes[0] == (byte)0xef && bytes[1] == (byte)0xbb && bytes[2] == (byte)0xbf) {
            offset = 3;
        }
        if (bytes.length - offset > MAX_CHARS * 4) throw new IOException(TOO_LONG);
        String text;
        try {
            ByteBuffer content = ByteBuffer.wrap(bytes, offset, bytes.length - offset);
            try {
                text = charset.newDecoder().decode(content).toString();
            } catch (CharacterCodingException error) {
                if (offset != 0) throw error;
                content.rewind();
                text = Charset.forName("GB18030").newDecoder().decode(content).toString();
            }
        } catch (CharacterCodingException error) {
            throw new IOException("无法识别 TXT 编码，请另存为 UTF-8。", error);
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t' && c != '\f')
                throw new IOException("检测到二进制内容，请选取纯文本文件。");
        }
        return text;
    }

    private static String docx(byte[] bytes) throws IOException {
        // ZIP local entries can precede large media. Bound all decompression, including skipped entries.
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] chunk = new byte[8192];
            int expanded = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    byte[] xml = readBytes(zip, MAX_BYTES, "Word 正文 XML 超过 8 MiB，请拆分文件。");
                    return documentXml(xml);
                }
                int n;
                while ((n = zip.read(chunk)) != -1) {
                    expanded += n;
                    if (expanded > 32 * 1024 * 1024) throw new IOException("Word 文件展开后过大，请拆分文件。");
                }
            }
        }
        throw new IOException("未找到 Word 正文，文件可能已加密或损坏。");
    }

    private static String documentXml(byte[] xml) throws IOException {
        WordText handler = new WordText();
        try {
            SAXParserFactory parsers = SAXParserFactory.newInstance();
            parsers.setNamespaceAware(true);
            XMLReader reader = parsers.newSAXParser().getXMLReader();
            reader.setFeature("http://xml.org/sax/features/external-general-entities", false);
            reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler);
            reader.setContentHandler(handler);
            reader.setErrorHandler(handler);
            reader.parse(new InputSource(new ByteArrayInputStream(xml)));
        } catch (Exception error) {
            if (handler.tooLong) throw new IOException(TOO_LONG);
            throw new IOException("无法解析 Word 正文，请确认文件可以正常打开。", error);
        }
        return handler.text.toString().trim();
    }

    private static final class WordText extends DefaultHandler2 {
        final StringBuilder text = new StringBuilder();
        boolean body, inText, tooLong;
        int deletedDepth;
        private boolean word(String uri) {
            return "http://schemas.openxmlformats.org/wordprocessingml/2006/main".equals(uri)
                    || "http://purl.oclc.org/ooxml/wordprocessingml/main".equals(uri);
        }
        @Override public void startDTD(String name, String publicId, String systemId) throws SAXException {
            throw new SAXException("Word documents cannot declare a DTD.");
        }
        @Override public void startElement(String uri, String name, String q, Attributes attributes) throws SAXException {
            if (!word(uri)) return;
            if ("body".equals(name)) body = true;
            if (!body) return;
            if ("del".equals(name) || "moveFrom".equals(name)) deletedDepth++;
            if (deletedDepth != 0) return;
            if ("t".equals(name)) inText = true;
            if ("tab".equals(name)) append('\t');
            if ("br".equals(name) || "cr".equals(name)) append('\n');
        }
        @Override public void endElement(String uri, String name, String q) throws SAXException {
            if (!word(uri) || !body) return;
            if (deletedDepth == 0) {
                if ("t".equals(name)) inText = false;
                if ("p".equals(name)) append('\n');
            }
            if ("del".equals(name) || "moveFrom".equals(name)) deletedDepth--;
            if ("body".equals(name)) body = false;
        }
        private void append(char c) throws SAXException {
            limit(1);
            text.append(c);
        }
        @Override public void characters(char[] chars, int start, int length) throws SAXException {
            if (inText && deletedDepth == 0) {
                limit(length);
                text.append(chars, start, length);
            }
        }
        private void limit(int length) throws SAXException {
            // A final structural paragraph break is trimmed after parsing.
            if (length > MAX_CHARS + 1 - text.length()) {
                tooLong = true;
                throw new SAXException(TOO_LONG);
            }
        }
    }
}
