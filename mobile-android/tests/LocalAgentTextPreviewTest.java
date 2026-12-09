package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class LocalAgentTextPreviewTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        check(read(new byte[0]).text.isEmpty(), "empty text");
        String source = "\uFEFF日志\r\n[abc]\n🙂\n[abc]";
        LocalAgentTextPreview doc = read(source.getBytes(StandardCharsets.UTF_8));
        check(doc.text.equals(source.substring(1)), "strip only BOM and preserve CRLF and emoji");
        int first = doc.find("[abc]", 0), second = doc.find("[abc]", first + 1);
        check(first == doc.text.indexOf("[abc]") && second > first, "literal next match");
        check(doc.find("[abc]", second + 1) == first && doc.find("不存在", 0) == -1, "wrap and no match");
        String prefix = repeated('a', LocalAgentTextPreview.PAGE_CHARS - 1);
        doc = read((prefix + "🦊\r\nEND").getBytes(StandardCharsets.UTF_8));
        check(doc.pages() == 2 && doc.page(0).equals(prefix) && doc.page(1).startsWith("🦊"), "page preserves surrogate pair");
        check(doc.pageAt(prefix.length() - 1) == 0 && doc.pageAt(prefix.length()) == 1, "match at page start");
        int cap = LocalAgentTextPreview.MAX_BYTES;
        byte[] limited = new byte[cap + 5];
        Arrays.fill(limited, (byte)'z');
        System.arraycopy("🦊".getBytes(StandardCharsets.UTF_8), 0, limited, cap - 1, 4);
        doc = read(limited);
        check(doc.truncated && doc.text.length() == cap - 1, "valid UTF-8 cut at the limit");
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < doc.pages(); i++) joined.append(doc.page(i));
        check(joined.toString().equals(doc.text), "all accessible pages reconstruct prefix");
        byte[] exact = new byte[cap];
        Arrays.fill(exact, (byte)'x');
        check(!read(exact).truncated, "exact byte cap");
        rejected(new byte[]{'a', 0, 'b'});
        rejected(new byte[]{(byte)0xc2});
        limited[100] = (byte)0xff;
        rejected(limited);
        System.out.println("LocalAgentTextPreviewTest: " + checks + " assertions passed");
    }
    private static String repeated(char c, int n) { char[] arr = new char[n]; Arrays.fill(arr, c); return new String(arr); }
    private static LocalAgentTextPreview read(byte[] bytes) throws Exception { return LocalAgentTextPreview.read(new ByteArrayInputStream(bytes)); }
    private static void rejected(byte[] bytes) throws Exception {
        try { read(bytes); throw new AssertionError("malformed/binary input accepted"); }
        catch (LocalAgentTextPreview.FormatException expected) { checks++; }
    }
    private static void check(boolean value, String reason) { if (!value) throw new AssertionError(reason); checks++; }
}
