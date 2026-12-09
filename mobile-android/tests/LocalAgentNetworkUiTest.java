package local.ai.anywhere;

/** Host tests for one-time settings return sampling and precise model-error affordances. */
public final class LocalAgentNetworkUiTest {
    private static int checks;
    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); checks++; }
    public static void main(String[] args) throws Exception {
        LocalAgentNetworkUi.SettingsReturn returning = new LocalAgentNetworkUi.SettingsReturn();
        check(!returning.consume(true), "ordinary foreground resume does not trigger a network sample");
        returning.opened();
        check(!returning.consume(true), "launch submission alone is not a settings return");
        returning.left();
        check(!returning.consume(false), "activity result in background waits for the original foreground UI");
        check(returning.consume(true), "first foreground return allows one fresh network read");
        check(!returning.consume(true), "duplicate onResume cannot duplicate a sample or local receipt");
        returning.left();
        check(!returning.consume(true), "late activity result after resume cannot sample again");
        returning.opened(); returning.left();
        check(returning.consume(true), "a later user-opened settings visit can be checked again");
        returning.opened(); returning.left(); returning.clear();
        check(!returning.consume(true), "closing or changing chat revokes the pending return");
        returning.left();
        check(!returning.consume(true), "late result for a closed chat remains ignored");
        returning.opened(); returning.clear();
        check(!returning.consume(true), "a rejected settings intent never becomes a successful return");
        returning.opened(); returning.left();
        check(!returning.opened(), "repeated launch tap cannot stack another settings panel");
        check(returning.consume(true), "duplicate launch tap does not erase the original return");
        check(returning.opened(), "a completed visit permits a new explicit settings launch");
        check(!returning.consume(true), "a fresh settings visit does not inherit the previous return marker");
        returning.left(); check(returning.consume(true), "new visit still records its own actual return");
        for (LocalAgentRunner.Code code : LocalAgentRunner.Code.values()) {
            boolean expected = code == LocalAgentRunner.Code.NETWORK || code == LocalAgentRunner.Code.TIMEOUT;
            check(LocalAgentNetworkUi.isNetworkFailure(code) == expected, "network shortcut is determined by exact error kind: " + code);
        }
        check(!LocalAgentNetworkUi.isNetworkFailure(null), "local or unclassified failures do not imply network trouble");
        org.json.JSONArray transcript = new org.json.JSONArray()
                .put(new org.json.JSONObject().put("role", "network").put("text", "older turn receipt"))
                .put(new org.json.JSONObject().put("role", "user").put("text", "current request"))
                .put(new org.json.JSONObject().put("role", "network").put("text", "actual before and after"))
                .put(new org.json.JSONObject().put("role", "event").put("text", "waiting for model"));
        String original = transcript.toString();
        java.util.Set<String> visible = LocalAgentUi.currentNetworkReceipts(transcript);
        check(visible.size() == 1 && visible.contains("actual before and after"), "full mode skips only the identical local network receipt in this turn");
        check(!visible.contains("older turn receipt") && !visible.contains("actual before and after altered"), "older and nonidentical tool receipts stay eligible for display");
        check(original.equals(transcript.toString()), "finding duplicate display text never mutates chat or model history");
        transcript.put(new org.json.JSONObject().put("role", "user").put("text", "next request"));
        check(LocalAgentUi.currentNetworkReceipts(transcript).isEmpty(), "a new question does not inherit display deduplication from another turn");
        System.out.println("LocalAgentNetworkUiTest: " + checks + " checks passed (no Android settings or device operations)");
    }
}
