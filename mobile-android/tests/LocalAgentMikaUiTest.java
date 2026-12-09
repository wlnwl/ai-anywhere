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
        System.out.println("LocalAgentMikaUiTest: " + checks + " checks passed (no device or task operations)");
    }
}
