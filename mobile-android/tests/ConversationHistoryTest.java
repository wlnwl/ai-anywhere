package local.ai.anywhere;

import org.json.JSONObject;
import java.util.List;

public final class ConversationHistoryTest {
    public static void main(String[] args) throws Exception {
        JSONObject snapshot = new JSONObject("{\"turns\":["
                + "{\"id\":\"new\",\"items\":[{\"type\":\"userMessage\",\"text\":\"same\"},"
                + "{\"type\":\"agentMessage\",\"text\":\"new reply\",\"content\":[{\"type\":\"text\",\"text\":\"duplicate\"}]}]},"
                + "{\"id\":\"old\",\"items\":[{\"type\":\"userMessage\",\"text\":\"same\"},"
                + "{\"type\":\"agentMessage\",\"text\":\"old reply\"},"
                + "{\"type\":\"commandExecution\",\"output\":\"private tool output\"}]}]}");
        List<ConversationHistory.Message> rows = ConversationHistory.parse(snapshot);
        check(rows.size() == 4, "only conversation text, without duplicate fields or tool JSON");
        check(rows.get(1).text.equals("old reply") && rows.get(3).text.equals("new reply"), "descending turns become chronological");
        check(rows.get(0).kind.equals("user") && rows.get(1).kind.equals("assistant"), "message roles");
        check(!rows.get(0).id.equals(rows.get(2).id), "same user text in different turns remains distinct");
        List<ConversationHistory.Message> repeated = ConversationHistory.parse(snapshot);
        check(rows.get(0).id.equals(repeated.get(0).id), "stable snapshot IDs");
        JSONObject expanded = new JSONObject(snapshot.toString());
        expanded.getJSONArray("turns").getJSONObject(0).getJSONArray("items").put(new JSONObject("{\"type\":\"agentMessage\",\"text\":\"later reply\"}"));
        check(rows.get(2).id.equals(ConversationHistory.parse(expanded).get(2).id), "adding assistant output preserves user identity");
        JSONObject legacy = new JSONObject("{\"thread\":{\"turns\":[{\"id\":\"legacy\",\"items\":["
                + "{\"type\":\"userMessage\",\"content\":[{\"type\":\"input_text\",\"text\":\"part one\"},{\"type\":\"image\",\"url\":\"secret\"},{\"type\":\"text\",\"text\":\"part two\"}]},"
                + "{\"type\":\"assistantMessage\",\"content\":[{\"type\":\"text\",\"text\":\"legacy reply\"}]}]}]}}");
        List<ConversationHistory.Message> legacyRows = ConversationHistory.parse(legacy);
        check(legacyRows.size() == 2 && legacyRows.get(0).text.equals("part one\npart two"), "legacy text-only content");
        check(ConversationHistory.parse(new JSONObject()).isEmpty(), "missing turns");
        check(ConversationHistory.parse(new JSONObject("{\"turns\":[null,{}, {\"items\":[null,{}, {\"type\":\"agentMessage\",\"text\":\"\"}]}]}")).isEmpty(), "malformed/empty items");
        JSONObject rollout = new JSONObject("{\"turns\":[{\"id\":\"rollout:t:0:100\",\"items\":[{\"type\":\"userMessage\",\"text\":\"rollout user\",\"completedAt\":100}]}]}");
        String rolloutId = ConversationHistory.parse(rollout).get(0).id;
        rollout.getJSONArray("turns").getJSONObject(0).put("id", "rollout:t:20:200");
        check(rolloutId.equals(ConversationHistory.parse(rollout).get(0).id), "rollout window byte offsets don't churn IDs");
        JSONObject photo = new JSONObject("{\"turns\":[{\"items\":[{\"type\":\"userMessage\",\"text\":\"Look here\",\"attachment\":{\"path\":\"/original.png\",\"name\":\"shot.png\"}}]}]}");
        List<ConversationHistory.Message> images = ConversationHistory.parse(photo);
        check(images.size() == 1 && images.get(0).text.equals("Look here") && images.get(0).imagePath.equals("/original.png")
                && images.get(0).imageName.equals("shot.png"), "a reloaded screenshot stays on its original question");
        JSONObject history = new JSONObject().put("turns", new org.json.JSONArray());
        JSONObject turn = new JSONObject().put("id","one").put("status","inProgress");
        org.json.JSONArray items = new org.json.JSONArray()
                .put(new JSONObject().put("type","userMessage").put("text","issue and session marker"))
                .put(new JSONObject().put("type","agentMessage").put("text","first check").put("phase","commentary"));
        turn.put("items",items);
        history.getJSONArray("turns").put(turn);
        String sent = "issue and session marker";
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent) == null, "streaming reply ignored");
        turn.put("status","completed");
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent) == null, "commentary ignored");
        items.put(new JSONObject().put("type","agentMessage").put("text","final check").put("phase","final_answer"));
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent).text.equals("final check"), "current completed turn");
        StringBuilder longText = new StringBuilder(sent);
        while (longText.length() <= 4000) longText.append(" observation");
        items.getJSONObject(0).put("text", longText.substring(0, 4000) + "\n…（已截断）");
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),longText.toString()) != null, "desktop truncation of diagnostic results");
        items.getJSONObject(0).put("text", sent);
        turn.put("id", "rollout:t:0:100");
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent) == null, "missing turn identity ignored");
        turn.put("id", "one");
        items.getJSONObject(2).put("turnId","unrelated");
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent) == null, "cross-turn reply ignored");
        items.getJSONObject(2).remove("turnId");
        items.put(new JSONObject().put("type","userMessage").put("text","different question"));
        check(ConversationHistory.diagnosticReply(ConversationHistory.parse(history),sent) == null, "newer user message supersedes diagnosis");
        System.out.println("ConversationHistoryTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
