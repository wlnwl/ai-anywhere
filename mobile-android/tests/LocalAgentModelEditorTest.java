package local.ai.anywhere;

/** JVM coverage of credential reuse before requests and Gemini catalog selection in the native editor. */
public final class LocalAgentModelEditorTest {
    private static int checks;
    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); checks++; }
    private static void rejected(Runnable action, String why) {
        try { action.run(); throw new AssertionError(why); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    public static void main(String[] args) throws Exception {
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
        LocalAgentCredentials.Profile text = new LocalAgentCredentials.Profile("text-profile", "主账户", original);
        LocalAgentCredentials.Profile vision = new LocalAgentCredentials.Profile("vision-profile", "图片账户",
                new LocalAgentRunner.Config(openai, original.endpoint, "vision-model", "separate-secret"));
        java.util.List<LocalAgentCredentials.Profile> profiles = java.util.Arrays.asList(text, vision);
        LocalAgentCredentials.Snapshot roles = new LocalAgentCredentials.Snapshot(profiles, text.id,
                LocalAgentCredentials.VisionMode.PROFILE, vision.id);
        LocalAgentModelRolesUi.Selection edit = new LocalAgentModelRolesUi.Selection(roles);
        check(edit.mainId.equals(text.id) && edit.visionId.equals(vision.id), "role editor restores exact saved identities rather than matching model names");
        edit.mainId = ""; edit.mode = LocalAgentCredentials.VisionMode.OFF;
        check(roles.activeId.equals(text.id) && roles.visionMode == LocalAgentCredentials.VisionMode.PROFILE,
                "editing or cancelling a role form cannot mutate the saved role snapshot");
        check(edit.savedVisionId().isEmpty(), "OFF stores no dedicated configuration reference");
        edit.mode = LocalAgentCredentials.VisionMode.FOLLOW_MAIN;
        check(edit.savedVisionId().isEmpty(), "follow-main does not persist a stale dedicated reference");
        edit.mode = LocalAgentCredentials.VisionMode.PROFILE;
        check(edit.savedVisionId().equals(vision.id), "an explicitly selected dedicated role uses its original profile ID");
        String mainLabel = LocalAgentModelRolesUi.mainLabel(roles, text.id);
        check(mainLabel.contains("主账户") && mainLabel.contains("manual-model"), "main role identifies the account and model");
        check(!mainLabel.contains("saved-test-key"), "main role never displays the stored secret");
        String independent = LocalAgentModelRolesUi.visionLabel(roles, LocalAgentCredentials.VisionMode.PROFILE, vision.id, "");
        check(independent.contains("图片账户") && independent.contains("vision-model") && independent.contains("即使未设置主模型"),
                "dedicated image configuration remains explicit and usable without a main model");
        check(!independent.contains("separate-secret"), "image role never displays or duplicates the stored secret");
        check(LocalAgentModelRolesUi.visionLabel(roles, LocalAgentCredentials.VisionMode.FOLLOW_MAIN, "", text.id).contains("使用主模型 · 主账户"),
                "follow-main names the configuration it will follow");
        check(LocalAgentModelRolesUi.visionLabel(roles, LocalAgentCredentials.VisionMode.FOLLOW_MAIN, "", "").contains("尚未设置主模型"),
                "new installations do not claim a missing main model is configured");
        check(LocalAgentModelRolesUi.visionLabel(roles, LocalAgentCredentials.VisionMode.PROFILE, "", text.id).contains("尚未选择独立配置"),
                "selecting dedicated mode never auto-picks the first saved account");
        check(LocalAgentModelRolesUi.visionLabel(roles, LocalAgentCredentials.VisionMode.OFF, "", text.id).contains("已关闭"),
                "disabled and deleted-dedicated configuration state is visible");
        check(LocalAgentModelRolesUi.mainLabel(roles, "").contains("本机查询仍可使用"), "no main model does not imply offline features are disabled");
        org.json.JSONArray relayChannels = new org.json.JSONArray()
                .put(new org.json.JSONObject().put("id", "api:demo").put("name", "API")
                        .put("protocol", "ANTHROPIC").put("model", "api-default"))
                .put(new org.json.JSONObject().put("id", "pc-model:pc-A").put("name", "Codex · Desktop A")
                        .put("protocol", "OPENAI_COMPATIBLE").put("provider", "codex")
                        .put("models", new org.json.JSONArray().put("first").put("second")))
                .put(new org.json.JSONObject().put("id", "pc-model:pc-B").put("name", "agy · Desktop B")
                        .put("protocol", "OPENAI_COMPATIBLE").put("provider", "antigravity")
                        .put("online", false).put("model", "last-seen"));
        java.util.List<LocalAgentRelay.ModelOption> options = LocalAgentRelay.modelOptions(relayChannels);
        check(options.size() == 4 && options.get(0).computer() && options.get(1).model.equals("second"),
                "computer models appear together, preserving source model order");
        check(options.get(2).channelName.equals("agy · Desktop B") && !options.get(2).online, "offline computer keeps its model and identity");
        check(!options.get(3).computer() && options.get(3).online && options.get(3).protocol == LocalAgentRunner.Provider.ANTHROPIC,
                "legacy API list without presence still works");
        LocalAgentRelay.ModelOption pc = options.get(0);
        LocalAgentRunner.Config saved = LocalAgentRunner.Config.forRelay(pc.protocol, "https://relay.example.test:8443", pc.channelId, pc.model);
        LocalAgentRunner.Config restored = new LocalAgentRunner.Config(saved.provider, saved.endpoint, saved.model, saved.apiKey);
        check(restored.isRelay() && restored.relayChannelId().equals("pc-model:pc-A") && restored.relayOrigin().equals("https://relay.example.test:8443"),
                "saved computer model binds to the same computer and relay after reloading");
        check(LocalAgentRelay.friendlyError("phone_model_auth_required").contains("登录")
                && LocalAgentRelay.friendlyError("phone_model_offline").contains("离线")
                && LocalAgentRelay.friendlyError("phone_model_timeout").contains("时限"), "node diagnostics distinguish sign-in, offline and timeout");
        check(LocalAgentRelay.friendlyError("phone_model_list_timeout").contains("列表读取超时")
                && LocalAgentRelay.friendlyError("relay_disconnected").contains("连接已中断"),
                "catalogue timeout is distinct from a disconnected relay");
        String[][] connectorErrors = {
                {"unavailable", "重新选择"}, {"busy", "另一条请求"}, {"media_unsupported", "支持看图"}, {"attachment_limit", "减少页数"},
                {"invalid_request", "本次输入"}, {"invalid_tools", "工具定义"}, {"invalid_output", "格式"},
                {"no_final_text", "没有返回文字"}, {"runtime_unsupported", "版本"},
                {"seed_failed", "启动"}, {"runtime_failed", "运行失败"}
        };
        for (String[] error : connectorErrors)
            check(LocalAgentRelay.friendlyError("phone_model_" + error[0]).contains(error[1]), "diagnose " + error[0]);
        System.out.println("LocalAgentModelEditorTest: " + checks + " checks passed");
    }
}
