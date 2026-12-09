package local.ai.anywhere;

/** JVM coverage of credential reuse before requests and Gemini catalog selection in the native editor. */
public final class LocalAgentModelEditorTest {
    private static int checks;
    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); checks++; }
    private static void rejected(Runnable action, String why) {
        try { action.run(); throw new AssertionError(why); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    public static void main(String[] args) {
        LocalAgentRunner.Provider openai = LocalAgentRunner.Provider.OPENAI_COMPATIBLE;
        LocalAgentRunner.Config original = new LocalAgentRunner.Config(openai, "https://models.example.invalid/v1", "manual-model", "saved-test-key");
        check(LocalAgentModelProfilesUi.editorKey(openai, original.endpoint, "", original).equals("saved-test-key"), "same saved editor may query with blank key");
        check(LocalAgentModelProfilesUi.editorKey(openai, "https://MODELS.example.invalid/custom/v1", "  ", original).equals("saved-test-key"), "same authority allows unsaved path changes");
        rejected(() -> LocalAgentModelProfilesUi.editorKey(openai, "https://other.example.invalid", "", original), "saved credential never crosses host");
        rejected(() -> LocalAgentModelProfilesUi.editorKey(openai, "https://models.example.invalid:8443", "", original), "saved credential never crosses port");
        rejected(() -> LocalAgentModelProfilesUi.editorKey(LocalAgentRunner.Provider.ANTHROPIC, original.endpoint, "", original), "saved credential never crosses protocol");
        rejected(() -> LocalAgentModelProfilesUi.editorKey(openai, "https://models.example.invalid/invalid space", "", original), "invalid authority syntax cannot reuse saved key");
        check(LocalAgentModelProfilesUi.editorKey(LocalAgentRunner.Provider.ANTHROPIC, "https://other.example.invalid", " new-test-key ", original).equals("new-test-key"), "explicit replacement key can use another service");
        check(LocalAgentModelProfilesUi.editorKey(openai, "https://models.example.invalid", "", null).isEmpty(), "unsaved editor cannot borrow another profile key");

        LocalAgentRunner.Provider gemini = LocalAgentRunner.Provider.GEMINI;
        String old = "https://models.example.invalid/proxy/v1beta/models/old-model:generateContent";
        String selected = LocalAgentModelProfilesUi.selectedModelEndpoint(gemini, old, "new-model");
        check(selected.equals("https://models.example.invalid/proxy/v1beta/models/new-model:generateContent"), "catalog choice changes only Gemini model suffix");
        LocalAgentRunner.Config changed = new LocalAgentRunner.Config(gemini, selected, "new-model", "test-key");
        check(changed.model.equals("new-model") && changed.endpoint.equals(selected), "selected Gemini id can be saved and used without stale suffix");
        check(LocalAgentModelProfilesUi.selectedModelEndpoint(gemini, old, "models/new-model").equals(selected), "qualified Gemini catalog id has one models path");
        check(LocalAgentModelProfilesUi.selectedModelEndpoint(gemini, "https://models.example.invalid/proxy/v1", "new-model").equals("https://models.example.invalid/proxy/v1"), "Gemini base address remains editable base address");
        check(LocalAgentModelProfilesUi.selectedModelEndpoint(openai, original.endpoint, "custom-model").equals(original.endpoint), "OpenAI custom model never rewrites endpoint");
        rejected(() -> LocalAgentModelProfilesUi.selectedModelEndpoint(gemini, old, "other/path"), "catalog model cannot inject endpoint path");
        rejected(() -> LocalAgentModelProfilesUi.selectedModelEndpoint(gemini, old, "new?key=private"), "catalog model cannot inject query credentials");
        check(original.model.equals("manual-model") && original.apiKey.equals("saved-test-key"), "helper operations do not mutate saved config");
        System.out.println("LocalAgentModelEditorTest: " + checks + " checks passed");
    }
}
