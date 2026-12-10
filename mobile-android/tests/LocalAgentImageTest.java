package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.Base64;

/** JVM tests of the picker read bound and persistence boundary; bitmap decoding is Android-only. */
public final class LocalAgentImageTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Token token = new Token();
        ByteArrayOutputStream copied = new ByteArrayOutputStream();
        LocalAgentImage.copy(new ByteArrayInputStream(new byte[]{1,2,3}), copied, token);
        check(copied.size() == 3, "selected source bytes copied unchanged within bound");
        final int[] written = {0};
        InputStream oversized = new InputStream() {
            int remaining = LocalAgentImage.MAX_SOURCE_BYTES + 1;
            @Override public int read() { return remaining-- > 0 ? 0 : -1; }
            @Override public int read(byte[] bytes, int offset, int length) {
                if (remaining <= 0) return -1; int count = Math.min(length, remaining); remaining -= count; return count;
            }
        };
        try {
            LocalAgentImage.copy(oversized, new OutputStream() {
                @Override public void write(int value) { written[0]++; }
                @Override public void write(byte[] bytes, int offset, int count) { written[0] += count; }
            }, token);
            throw new AssertionError("Oversize source accepted");
        } catch (IOException expected) { check(written[0] <= LocalAgentImage.MAX_SOURCE_BYTES, "20 MiB bound before excess bytes written"); }
        token.cancelled = true;
        try { LocalAgentImage.copy(new ByteArrayInputStream(new byte[]{1}), copied, token); throw new AssertionError("Cancelled image read continued"); }
        catch (InterruptedIOException expected) { checks++; }
        byte[] jpeg = {(byte)255,(byte)216,0,1,(byte)255,(byte)217};
        LocalAgentImage.Image selected = new LocalAgentImage.Image(jpeg, 1, 1);
        JSONObject user = new JSONObject().put("role", "user").put("content", "看看这张图片"); selected.attach(user);
        check(user.getJSONObject("_localImage").getString("data").equals(Base64.getEncoder().encodeToString(jpeg)), "only explicit attach creates image model input");
        try { selected.attach(new JSONObject().put("role", "assistant")); throw new AssertionError("Assistant attached image"); }
        catch (IllegalArgumentException expected) { checks++; }
        String secret = "IMAGE_BYTES_MUST_NOT_PERSIST";
        JSONArray history = new JSONArray().put(user).put(new JSONObject().put("role", "assistant").put("content", "已查看")
                .put("_localAnthropic", new JSONObject().put("content", new JSONArray()
                        .put(new JSONObject().put("type", "image").put("source", new JSONObject().put("data", secret)))
                        .put(new JSONObject().put("type", "thinking").put("signature", "normal-native-signature"))))
                .put("_localGemini", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg").put("data", secret))))));
        history.put(new JSONObject().put("role", "user").put("content", "新的文字问题"));
        history.put(new JSONObject().put("role", "assistant").put("content", "文字答复")
                .put("_localGemini", new JSONObject().put("parts", new JSONArray().put(
                        new JSONObject().put("thoughtSignature", "text-only-signature")))));
        JSONArray saved = LocalAgentImage.forStorage(history);
        check(!saved.toString().contains(secret) && !saved.toString().contains(user.getJSONObject("_localImage").getString("data")), "native and local image bytes stripped from persistent copy");
        check(saved.getJSONObject(0).getString("content").contains("图片未保存在会话文件中"), "saved conversation has explicit omitted-image marker");
        check(!saved.toString().contains("normal-native-signature"), "opaque state from an image turn stays in that model run");
        check(saved.toString().contains("text-only-signature"), "text-only native tool history remains replayable to its owner");
        check(!LocalAgentImage.forStorage(new JSONArray().put(saved.getJSONObject(0)).put(history.getJSONObject(1))).toString().contains("normal-native-signature"),
                "older stored chats with an omitted image marker also shed image-derived opaque state");
        check(history.getJSONObject(0).has("_localImage") && history.toString().contains(secret), "storage sanitation never mutates active in-memory image context");
        check(LocalAgentImage.forStorage(saved).toString().equals(saved.toString()), "persistent sanitation is idempotent");
        for (LocalAgentAttachment attached : new LocalAgentAttachment[]{
                new LocalAgentAttachment("草稿.docx", "private document body"),
                new LocalAgentAttachment("报告.pdf", "%PDF-1.4\nprivate PDF bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8))}) {
            JSONObject msg = new JSONObject().put("role", "user").put("content", "请阅读");
            attached.attach(msg);
            JSONArray active = new JSONArray().put(msg).put(new JSONObject().put("role", "assistant").put("content", "已阅读")
                    .put("_localResponses", new JSONObject().put("reasoning", "opaque-private-state")));
            String attachedBytes = msg.has("_localPdf") ? msg.getJSONObject("_localPdf").getString("data") : "private document body";
            JSONArray persisted = LocalAgentImage.forStorage(active);
            check(active.toString().contains(attachedBytes) && msg.has("_localDocumentCaption"), "active turn keeps the selected contents");
            check(persisted.getJSONObject(0).getString("content").equals("请阅读\n[已附加文件：" + attached.fileName + "]"), "saved caption preserves the original prompt and filename");
            check(!persisted.toString().contains(attachedBytes) && !persisted.toString().contains("_localPdf")
                    && !persisted.toString().contains("_localDocumentCaption") && !persisted.toString().contains("opaque-private-state"), "stored turn excludes document body and derived native state");
            check(LocalAgentImage.forStorage(persisted).toString().equals(persisted.toString()), "document storage is idempotent");
        }
        java.util.Map<Integer, LocalAgentImage.Image> pages = new java.util.TreeMap<>();
        try { new LocalAgentAttachment(pages); throw new AssertionError("Empty PDF selection accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        for (int page = 0; page < 4; page++) pages.put(page, selected);
        check("1、2、3、4".equals(new LocalAgentAttachment(pages).pageNumbers), "four selected pages accepted");
        pages.put(4, selected);
        try { new LocalAgentAttachment(pages); throw new AssertionError("Fifth PDF page accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        pages.clear();
        pages.put(0, new LocalAgentImage.Image(new byte[LocalAgentImage.MAX_IMAGE_BYTES], 1, 1));
        pages.put(2, selected);
        try { new LocalAgentAttachment(pages); throw new AssertionError("Excess combined page data accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        System.out.println("LocalAgentImageTest: " + checks + " checks passed (bounded copy and no persistent image payload; Android decode not simulated)");
    }
    private static final class Token implements LocalAgentRunner.Cancellation {
        boolean cancelled;
        public boolean isCancelled() { return cancelled; }
        public void throwIfCancelled() throws InterruptedIOException { if (cancelled) throw new InterruptedIOException(); }
        public void onCancel(Runnable action) { if (cancelled && action != null) action.run(); }
    }
    private static void check(boolean ok, String text) { if (!ok) throw new AssertionError(text); checks++; }
}
