package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

/** Command routing and local-only import boundaries; native lifecycle is covered by the UI fixture. */
public final class LocalAgentMikaUiTest {
    private static int checks;
    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); checks++; }
    public static void main(String[] args) throws Exception {
        for (String command : new String[]{"/Mika", "/mIkA 任务", " /MIKA\n任务\t", "\u3000/Mika\u3000任务\u3000"}) {
            check(LocalAgentMikaUi.matches(command), "local routing consumes explicit command: " + command);
            check(LocalAgentMikaUi.listsTasks(command), "list commands work without a model: " + command);
        }
        for (String command : new String[]{"/Mika 删除所有记录", "/mika 打开时钟", "/Mika 任务 全部", "/Mika\t设置闹钟"}) {
            check(LocalAgentMikaUi.matches(command), "all explicit Mika goals are intercepted before model and queue");
            check(!LocalAgentMikaUi.listsTasks(command), "an action must never masquerade as a read-only list");
        }
        for (String ordinary : new String[]{null, "", "/MikaTask", "/Mika任务", "解释 /Mika 命令", "```\n/Mika 任务\n```", "查看 Mika"})
            check(!LocalAgentMikaUi.matches(ordinary), "ordinary text, model quotations and noncommand prefixes are not commands");
        check(LocalAgentMikaUi.listTitle("任务\n第二行\r结束").equals("任务 第二行 结束"), "list title occupies one line rather than rendering a full task body");
        check(LocalAgentMikaUi.listTitle(String.join("", java.util.Collections.nCopies(4000, "字"))).length() == 160,
                "a long public task goal cannot create a 4000-character list row");
        JSONObject chat = new JSONObject()
                .put("id", "original-chat").put("draft", "已编辑的下一条草稿")
                .put("history", new JSONArray().put(new JSONObject().put("role", "user").put("content", "模型收到过的问题")))
                .put("transcript", new JSONArray().put(new JSONObject().put("role", "assistant").put("text", "旧回答")))
                .put("queueReceipts", new JSONArray().put("item:claim"))
                .put("pending", true).put("skills", new JSONArray().put("chosen-skill"));
        String original = chat.toString(), history = chat.getJSONArray("history").toString();
        String preview = "Mika 任务\n任务编号：task-1\n答复\n第二行\n未确认：结果尚未核对";
        JSONObject saved = LocalAgentMikaUi.withReceipt(chat, preview);
        check(original.equals(chat.toString()), "saving a preview does not mutate the original chat before durable commit");
        check(history.equals(saved.getJSONArray("history").toString()), "task text never becomes model history");
        check(saved.getString("draft").equals("已编辑的下一条草稿"), "independent composer draft remains intact");
        check(saved.getString("id").equals("original-chat") && saved.getBoolean("pending"), "import does not replace chat or pending task state");
        check(saved.getJSONArray("queueReceipts").toString().equals(chat.getJSONArray("queueReceipts").toString()), "import is not a queue completion");
        check(saved.getJSONArray("skills").toString().equals(chat.getJSONArray("skills").toString()), "selected knowledge remains unchanged");
        JSONArray rows = saved.getJSONArray("transcript");
        check(rows.length() == 2 && rows.getJSONObject(0).getString("text").equals("旧回答"), "existing local rows survive");
        check(rows.getJSONObject(1).getString("role").equals("mika"), "preview has a visible non-tool role in summary and full views");
        check(rows.getJSONObject(1).getString("text").equals(preview), "only the exact reviewed text is imported");
        JSONObject empty = LocalAgentMikaUi.withReceipt(new JSONObject().put("id", "empty"), preview);
        check(empty.getJSONArray("transcript").length() == 1 && !empty.has("history"), "an empty chat gains no fabricated model messages");
        localReadContract(); connectionModes();
        System.out.println("LocalAgentMikaUiTest: " + checks + " checks passed (no device or task operations)");
    }
    private interface Checked { void run() throws Exception; }
    private static void rejected(Checked operation) throws Exception {
        try { operation.run(); throw new AssertionError("invalid local response accepted"); }
        catch (java.io.IOException expected) { check(!expected.getMessage().contains("PRIVATE_RESPONSE"), "untrusted provider error body is never displayed"); }
    }
    private static void localReadContract() throws Exception {
        String nonce = "a1b2c3d4-1234-4567-8910-abcdef123456";
        check(MikaLocalRead.trusted("com.wangzan101.mika.dev", MikaLocalRead.CERT.toLowerCase(java.util.Locale.ROOT)), "known Dev signing pin accepted");
        check(!MikaLocalRead.trusted("com.wangzan101.mika", MikaLocalRead.CERT), "release package cannot substitute for pinned Dev");
        check(!MikaLocalRead.trusted(MikaLocalRead.PACKAGE, "00"), "another signer cannot substitute for Dev");
        check(MikaLocalRead.validGrant(nonce, nonce, 1, MikaLocalRead.AUTHORITY, true), "exact explicit-activity result accepted");
        check(!MikaLocalRead.validGrant(nonce, java.util.UUID.randomUUID().toString(), 1, MikaLocalRead.AUTHORITY, true), "old authorization nonce rejected");
        check(!MikaLocalRead.validGrant(nonce, nonce, 2, MikaLocalRead.AUTHORITY, true), "unknown grant protocol rejected");
        check(!MikaLocalRead.validGrant(nonce, nonce, 1, "other.authority", true), "result cannot choose a different provider");
        check(!MikaLocalRead.validGrant(nonce, nonce, 1, MikaLocalRead.AUTHORITY, false), "denial is not a grant");
        check(!MikaLocalRead.validGrant("bad", "bad", 1, MikaLocalRead.AUTHORITY, true), "malformed nonce rejected");
        String metadata = "{\"api_version\":1,\"access\":\"local_read_only\",\"capabilities\":[\"tasks_read\"]}";
        check(MikaLocalRead.localMetadata(MikaLocalRead.decode(true, 200, metadata)).equals(metadata), "local metadata explicitly declares read-only capabilities");
        rejected(() -> MikaLocalRead.localMetadata("{\"api_version\":1,\"capabilities\":[\"tasks\"]}"));
        rejected(() -> MikaLocalRead.decode(true, 200, "not json"));
        rejected(() -> MikaLocalRead.decode(true, 200, String.join("", java.util.Collections.nCopies(262145, "x"))));
        for (String code : new String[]{"not_authorized", "locked", "access_denied", "not_found", "PRIVATE_RESPONSE"}) {
            rejected(() -> MikaLocalRead.decode(false, 403, new JSONObject().put("error", new JSONObject().put("code", code).put("message", "PRIVATE_RESPONSE")).toString()));
        }
        try { MikaLocalRead.decode(false, 403, "{\"error\":{\"code\":\"not_authorized\"}}"); }
        catch (MikaLocalRead.ReadException denied) { check(denied.getMessage().contains("没有切换到令牌连接"), "revocation explains no automatic fallback"); }
    }
    private static void connectionModes() throws Exception {
        java.util.Map<String,Object> data = new java.util.HashMap<>();
        final boolean[] fail = {false};
        android.content.SharedPreferences prefs = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                LocalAgentMikaUiTest.class.getClassLoader(), new Class<?>[]{android.content.SharedPreferences.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getString")) return data.containsKey(args[0]) ? data.get(args[0]) : args[1];
                    if (method.getName().equals("edit")) {
                        java.util.Map<String,Object> writes = new java.util.HashMap<>();
                        return java.lang.reflect.Proxy.newProxyInstance(LocalAgentMikaUiTest.class.getClassLoader(), new Class<?>[]{android.content.SharedPreferences.Editor.class}, (editor, edit, values) -> {
                            if (edit.getName().equals("putString")) { writes.put((String) values[0], values[1]); return editor; }
                            if (edit.getName().equals("commit")) { if (fail[0]) return false; data.putAll(writes); return true; }
                            throw new AssertionError(edit.getName());
                        });
                    }
                    throw new AssertionError(method.getName());
                });
        MikaCredentials credentials = new MikaCredentials(prefs);
        check(credentials.mode() == MikaCredentials.Mode.DISCONNECTED, "fresh install is disconnected");
        rejected(() -> credentials.select(MikaCredentials.Mode.LEGACY));
        data.put("token", "untouched-keystore-ciphertext"); data.put("port", 8765); data.put("development", true);
        check(credentials.mode() == MikaCredentials.Mode.LEGACY, "old token config transparently remains legacy");
        credentials.select(MikaCredentials.Mode.LOCAL_READ);
        check(credentials.mode() == MikaCredentials.Mode.LOCAL_READ && data.get("connection_mode").equals("local_read"), "grant persists only selected local mode");
        check(data.get("token").equals("untouched-keystore-ciphertext") && data.get("port").equals(8765), "local mode preserves old token without reading or copying it");
        fail[0] = true; rejected(() -> credentials.select(MikaCredentials.Mode.DISCONNECTED)); fail[0] = false;
        check(credentials.mode() == MikaCredentials.Mode.LOCAL_READ, "failed save cannot silently change active route");
        credentials.select(MikaCredentials.Mode.DISCONNECTED);
        check(credentials.mode() == MikaCredentials.Mode.DISCONNECTED && credentials.hasToken(), "disconnect does not silently activate old token");
        credentials.select(MikaCredentials.Mode.LEGACY);
        check(credentials.mode() == MikaCredentials.Mode.LEGACY, "explicit selection restores existing token route");
        data.put("connection_mode", "future-unknown");
        check(credentials.mode() == MikaCredentials.Mode.DISCONNECTED, "unknown saved connection mode fails closed");
    }
}
