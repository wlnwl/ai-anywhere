package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalAgentUiHistoryTest {
    private static int checks;
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    public static void main(String[] args) throws Exception {
        phoneTaskRoutes();
        appLinkRoutes();
        performanceRoutes();
        fileRoutes();
        readinessRoutes();
        check(LocalAgentAppQuery.keyword("/应用").equals(""), "bare offline command lists the first page");
        check(LocalAgentAppQuery.keyword("我手机装了哪些应用？").equals("")
                && LocalAgentAppQuery.keyword("我手机装了哪些应用？帮我打开时钟") == null,
                "single-purpose inventory question works offline; compound actions remain available to the model");
        check(LocalAgentAppQuery.keyword("  /应用　音乐 ").equals("音乐"), "accept Android keyboard spaces");
        check(LocalAgentAppQuery.keyword("/应用程序") == null && LocalAgentAppQuery.keyword("帮我找音乐") == null,
                "natural questions still use the model");
        check(!LocalAgentAppQuery.includeWork(LocalAgentAppQuery.keyword("/应用 时钟")), "ordinary offline search stays in the current profile");
        String workQuery = LocalAgentAppQuery.keyword("/应用 --含工作　时钟");
        check(LocalAgentAppQuery.includeWork(workQuery) && LocalAgentAppQuery.searchText(workQuery).equals("时钟"),
                "explicit scope switch includes work profiles without changing the actual keyword");
        check(LocalAgentAppQuery.includeWork(LocalAgentAppQuery.keyword("/工作应用"))
                && LocalAgentAppQuery.searchText(LocalAgentAppQuery.keyword("/工作应用")).isEmpty(), "bare work alias includes work in first-page browsing");
        check(LocalAgentAppQuery.searchText(LocalAgentAppQuery.keyword(" /工作应用 音乐 ")).equals("音乐"), "work alias supports an exact search term");
        check(LocalAgentAppQuery.keyword("/工作应用程序") == null && !LocalAgentAppQuery.includeWork("--含工作时钟"),
                "scope flag and alias require boundaries rather than silently expanding a search prefix");
        JSONObject page = new JSONObject().put("total", 2).put("apps", new JSONArray()
                .put(new JSONObject().put("label", "时钟").put("package", "sample.clock")));
        String apps = LocalAgentAppQuery.format(page);
        check(apps.contains("2 个") && apps.contains("前 1 个") && apps.contains("时钟 · 当前资料\nsample.clock") && apps.contains("翻页"),
                "offline chat names the app, identifies its package and explains partial coverage");
        check(LocalAgentAppQuery.format(new JSONObject().put("total", 0)).contains("没有匹配项"), "empty search is explicit");
        JSONObject profiles = new JSONObject().put("total", 2).put("profile_notice", "本次明确包含系统可访问的工作资料。")
                .put("apps", new JSONArray().put(new JSONObject().put("label", "时钟").put("package", "sample.clock").put("profile_label", "当前资料"))
                        .put(new JSONObject().put("label", "时钟").put("package", "sample.clock").put("profile_label", "工作/其他资料 · 10")))
                .put("profiles", new JSONArray().put(new JSONObject().put("label", "工作/其他资料 · 11").put("available", false).put("reason", "资料已暂停")));
        String copies = LocalAgentAppQuery.format(profiles);
        check(copies.contains("时钟 · 当前资料\nsample.clock") && copies.contains("时钟 · 工作/其他资料 · 10\nsample.clock"),
                "same package in different profiles remains visibly distinguishable");
        check(copies.contains("本次明确包含") && copies.contains("工作/其他资料 · 11：资料已暂停"), "scope and unavailable profiles remain explicit");
        check(copies.contains("/工作应用") && copies.contains("默认只查当前资料"), "local replies teach opt-in without silently expanding the next search");
        String marker = "【当前对话主动选用的本机技能与知识】\n";
        JSONArray history = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "persistent instructions"))
                .put(new JSONObject().put("role", "system").put("content", marker + "old private selected knowledge"))
                .put(new JSONObject().put("role", "user").put("content", "original question"))
                .put(new JSONObject().put("role", "assistant").put("content", marker + "quoted reference, not a system instruction")
                        .put("tool_calls", new JSONArray().put(new JSONObject().put("id", "tool-1").put("type", "function")
                                .put("function", new JSONObject().put("name", "read_device_status").put("arguments", "{\"topic\":\"memory\"}")))))
                .put(new JSONObject().put("role", "tool").put("tool_call_id", "tool-1").put("content", "real previous tool result"));
        String before = history.toString();
        JSONArray next = LocalAgentUi.withoutKnowledge(history);
        check(next.length() == 4, "old selected knowledge snapshot removed");
        check(!next.toString().contains("old private selected knowledge"), "deselected or edited knowledge not silently sent again");
        check(next.getJSONObject(0).getString("content").equals("persistent instructions"), "unrelated system message retained");
        check(next.getJSONObject(1).getString("content").equals("original question"), "user context retained");
        check(next.getJSONObject(2).getString("content").startsWith(marker), "assistant quotation retained");
        check(next.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getString("id").equals("tool-1"), "tool request id retained");
        check(next.getJSONObject(3).getString("tool_call_id").equals("tool-1"), "tool response id retained");
        check(next.getJSONObject(3).getString("content").equals("real previous tool result"), "actual tool result retained");
        next.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).put("id", "changed");
        check(history.toString().equals(before), "request history is a deep copy");
        check(LocalAgentUi.withoutKnowledge(new JSONArray()).length() == 0, "empty conversation supported");
        check(LocalAgentUi.withoutKnowledge(new JSONArray().put(new JSONObject().put("role", "system").put("content", marker + "x"))).length() == 0, "removed selection leaves no empty system placeholder");
        String memoryMarker = "【当前对话主动选用的本机记忆与资料】\n";
        JSONArray selectedMemory = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", memoryMarker + "encrypted-library-secret"))
                .put(new JSONObject().put("role", "assistant").put("content", "past user-visible reply")
                        .put("_localAnthropic", new JSONObject().put("signature", "opaque-anthropic-signature"))
                        .put("_localGemini", new JSONObject().put("thoughtSignature", "opaque-gemini-signature")))
                .put(new JSONObject().put("role", "user").put("content", "describe this image")
                        .put("_localImage", new JSONObject().put("mimeType", "image/jpeg").put("data", "private-image-bytes")));
        JSONArray prepared = LocalAgentUi.withoutKnowledge(selectedMemory);
        check(prepared.length() == 2 && !prepared.toString().contains("encrypted-library-secret"), "memory system plaintext is never retained in chat history");
        check(prepared.getJSONObject(0).getJSONObject("_localAnthropic").getString("signature").equals("opaque-anthropic-signature"), "Anthropic opaque metadata retained");
        check(prepared.getJSONObject(0).getJSONObject("_localGemini").getString("thoughtSignature").equals("opaque-gemini-signature"), "Gemini opaque metadata retained");
        JSONArray stored = LocalAgentImage.forStorage(prepared);
        check(!stored.toString().contains("private-image-bytes") && !stored.getJSONObject(1).has("_localImage"), "image bytes omitted from persisted conversation");
        check(stored.getJSONObject(1).getString("content").contains("图片未保存在会话文件中"), "persisted image gets explicit placeholder");
        check(prepared.getJSONObject(1).has("_localImage"), "saving a copy keeps active model image context");
        check(stored.getJSONObject(0).getJSONObject("_localGemini").getString("thoughtSignature").equals("opaque-gemini-signature"), "storage filtering preserves provider signature");
        recallScope();
        System.out.println("LocalAgentUiHistoryTest: " + checks + " checks passed");
    }
    private static void readinessRoutes() throws Exception {
        for (String text : new String[]{"/手机 自检", " /手机　自检 ", "为什么 Agent 不能排查手机", "手机Agent还缺哪些权限？", "请检查一下手机 Agent 的配置", "手机Agent自检"}) {
            check(LocalAgentReadinessUi.matches(text), "precise readiness questions and explicit command are local without requiring a model");
            check(LocalAgentUi.nativeKind(text) == null, "readiness must not be replaced by old phone status sampling");
        }
        for (String text : new String[]{null, "", "手机最近很卡", "帮我排查手机", "为什么 Agent 不能排查手机并自动提权", "不要检查手机Agent权限",
                "写一篇为什么Agent不能排查手机的教程", "Agent能做什么", "/手机 自检并截屏", "为什么 Agent 不能排查朋友的手机"})
            check(!LocalAgentReadinessUi.matches(text), "ordinary tasks, tutorials, negation and extra actions do not trigger readiness shortcut");
        JSONObject report = new JSONObject().put("checks", new JSONArray()
                .put(new JSONObject().put("action", "app_settings")).put(new JSONObject().put("action", "diagnostic_settings"))
                .put(new JSONObject().put("action", "app_settings")).put(new JSONObject().put("action", "mika_settings")).put(new JSONObject().put("action", "phone_shell_settings"))
                .put(new JSONObject().put("action", "intent://untrusted")).put(new JSONObject().put("action", "none")));
        check(LocalAgentReadinessUi.actions(report).toString().equals("[app_settings, diagnostic_settings, phone_shell_settings]"), "repair links are deduplicated and restricted to fixed user-operated settings");
        check(LocalAgentReadinessUi.actions(new JSONObject()).isEmpty(), "absent checks cannot invent permission repair actions");
    }
    private static void fileRoutes() {
        for (String text : new String[]{"把文件分享到微信", "用 Chrome 分享文件", "请帮我把文件分享到 local.ai.anywhere.qa"}) {
            LocalAgentFileQuery.Request request = LocalAgentFileQuery.parse(text);
            check(request != null && request.mode == LocalAgentFileShare.Mode.SHARE && !request.explicit, "common share wording is recognized without inventing a file");
            check(LocalAgentFileQuery.local(request, false) && !LocalAgentFileQuery.local(request, true), "unconfigured share is native while configured chat uses the real model tool");
        }
        LocalAgentFileQuery.Request opened = LocalAgentFileQuery.parse("用 Chrome 打开文件");
        check(opened != null && opened.mode == LocalAgentFileShare.Mode.OPEN && opened.query.equals("Chrome"), "opening a file is distinct from sharing");
        for (String text : new String[]{"/分享文件", "/分享文件　微信", "/打开文件 Chrome"}) {
            LocalAgentFileQuery.Request request = LocalAgentFileQuery.parse(text);
            check(request != null && request.explicit && LocalAgentFileQuery.local(request, true), "explicit file shortcut stays native with a configured model");
        }
        check(LocalAgentFileQuery.parse("用工作版微信分享文件").workProfile, "work-copy request is rejected without substituting a current copy");
        for (String text : new String[]{null, "", "不要把文件分享到微信", "解释如何用 Chrome 打开文件", "用 Chrome 打开文件然后上传", "/分享文件夹 微信", "把文件分享到微信\n然后发送"})
            check(LocalAgentFileQuery.parse(text) == null, "negation, explanation and extra steps do not become offline actions");
        check(LocalAgentUi.appendExcerpt("原有草稿", "摘录").equals("原有草稿\n\n摘录"), "selected excerpt appends without replacing an existing draft");
        check(LocalAgentUi.appendExcerpt("", "摘录").equals("摘录"), "empty draft receives only the selected excerpt");
        check(LocalAgentUi.appendExcerpt("原有草稿", "").equals("原有草稿"), "empty selection does not mutate the draft");
        String maximum = new String(new char[32000]).replace('\0', 'x');
        check(LocalAgentUi.appendExcerpt("", maximum).length() == 32000, "exact excerpt limit is accepted");
        for (String[] pair : new String[][]{{"", maximum + "x"}, {maximum, maximum}}) {
            boolean rejected = false; try { LocalAgentUi.appendExcerpt(pair[0], pair[1]); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "oversized selection or combined draft is rejected before Android can truncate it");
        }
    }
    private static void performanceRoutes() {
        String[][] commands = {{"/手机 性能复查","overview"},{"/手机 内存复查","memory"},{"/手机 温度复查","thermal"},
                {"/手机 发热复查","thermal"},{"/手机 耗电复查","power"},{"/手机 电池复查","power"},{" /手机　状态复查 ","overview"}};
        for (String[] item : commands) {
            check(item[1].equals(PhonePerformanceQuery.explicit(item[0])), "explicit command maps to a fixed focus");
            check(item[1].equals(PhonePerformanceQuery.localFocus(item[0], false)) && item[1].equals(PhonePerformanceQuery.localFocus(item[0], true)), "explicit offline command stays local with or without model for chat and queue");
            check(LocalAgentUi.nativeKind(item[0]) == null, "trend command is not replaced by an instantaneous read");
        }
        String[][] natural = {{"手机最近很卡","overview"},{"我的手机发热严重","thermal"},{"手机耗电太快了","power"},
                {"这台手机内存不够用","memory"},{"我的手机最近特别卡，帮我找原因","overview"},{"这部手机电量掉得很快，怎么回事？","power"},
                {"请读取本机两次性能状态，完成后再回答","overview"},{"再测一次手机性能","overview"},{"比较两次手机性能读数","overview"},
                {"请帮我复查手机内存","memory"},{"对比本机两次温度读数","thermal"},{"读取两次手机电池状态","power"}};
        for (String[] item : natural) {
            check(item[1].equals(PhonePerformanceQuery.localFocus(item[0], false)), "unconfigured short complaint is a useful offline query");
            check(PhonePerformanceQuery.localFocus(item[0], true) == null, "configured model keeps control of multi-step diagnosis and queued model binding");
            check(LocalAgentUi.nativeKind(item[0]) == null, "natural complaint never leaks into old immediate-sample shortcut");
            check(item[1].equals(PhonePerformanceQuery.localFocus(item[0], true, false, "LOCAL")), "previously LOCAL queue item stays offline after a model is configured");
            check(PhonePerformanceQuery.localFocus(item[0], false, false, "OPENAI_COMPATIBLE") == null, "model-bound queue item cannot change to native when configuration disappears");
            check(PhonePerformanceQuery.localFocus(item[0], false, true, null) == null, "an attached image is never silently discarded by a natural-language fallback");
        }
        check(PhonePerformanceQuery.localFocus("/手机 性能复查", true, true, null) == null, "explicit command with attachment must retain the draft for correction rather than ignore media");
        check(PhonePerformanceQuery.localFocus("/手机 性能复查", true, false, "OPENAI_COMPATIBLE") == null, "a legacy model-bound queue command never silently changes its saved execution channel");
        for (String text : new String[]{null, "", "/手机 状态", "/手机 耗电复查然后清理", "不要查手机耗电", "朋友的手机最近很卡",
                "我的电脑最近很卡", "帮我写手机耗电很快的文章", "手机最近很卡，帮我卸载应用", "手机卡顿如何优化", "手机最近很卡\n并打开设置"})
            check(PhonePerformanceQuery.explicit(text) == null && PhonePerformanceQuery.natural(text) == null, "unrelated or compound actions retain existing routing");
        for (String text : new String[]{"请读取本机两次性能状态，然后打开设置", "复查手机内存，并删除后台应用", "再测一次手机性能，接着截图",
                "教我比较两次手机性能读数", "不要读取本机两次性能状态", "写一篇复查手机性能的教程", "比较两次朋友手机性能读数"}) {
            check(PhonePerformanceQuery.natural(text) == null, "compound instructions, tutorials and negations do not trigger offline sampling");
            check(LocalAgentUi.nativeKind(text) == null, "an unmatched recheck cannot be silently consumed by the old single-sample route");
        }
        check(LocalAgentUi.nativeKind("/手机 状态") == PhoneChatDiagnostics.Kind.PERFORMANCE, "existing explicit instantaneous status remains unchanged");
    }
    private static void appLinkRoutes() {
        String url = "https://example.test/path?q=%E4%B8%AD%E6%96%87&x=1#part-2";
        LocalAgentAppLinkQuery.Request request = LocalAgentAppLinkQuery.parse("用 AI Anywhere QA 接收器 打开 " + url);
        check(request != null && request.query.equals("AI Anywhere QA 接收器"), "explicit app name may contain spaces and is not guessed");
        check(request.url.equals(url) && !request.workProfile, "exact query and fragment survive offline parsing");
        request = LocalAgentAppLinkQuery.parse("请帮我用local.ai.anywhere.localagentqa打开" + url);
        check(request != null && request.query.equals("local.ai.anywhere.localagentqa") && request.url.equals(url), "phone input need not type separator spaces");
        request = LocalAgentAppLinkQuery.parse("帮我用　测试应用　打开　" + url);
        check(request != null && request.query.equals("测试应用"), "Android keyboard ideographic spaces are handled");
        check(LocalAgentAppLinkQuery.parse("用 工作资料里的时钟 打开 " + url).workProfile, "explicit work-profile intent cannot become a current-profile fallback");
        check(LocalAgentAppLinkQuery.parse("用 工作版浏览器 打开 " + url).workProfile, "explicit work copy is blocked rather than silently substituted");
        check(LocalAgentAppLinkQuery.parse("用 浏览器 打开 http://example.test") != null, "invalid insecure URL is handed to the shared validator, not a model");
        check(LocalAgentAppLinkQuery.parse("用 浏览器 打开 " + url + "。 ").url.endsWith("。"), "URL characters are not silently stripped or rewritten");
        for (String value : new String[]{null, "", "打开 " + url, "用 打开 " + url, "不要用 浏览器 打开 " + url,
                "解释怎么用 浏览器 打开 " + url, "用 浏览器 打开 " + url + " 然后提交表单", "用 浏览器\n打开 " + url,
                "用 浏览器 打开 intent://example", "用 浏览器 打开 file:///private"})
            check(LocalAgentAppLinkQuery.parse(value) == null, "only a single explicit supported link request uses offline handoff");
    }
    private static void phoneTaskRoutes() {
        for (String prefix : new String[]{"/手机任务", "/Mika", "/mIkA"}) {
            check(LocalAgentUi.taskCenterGoal(LocalAgentPhoneTask.goal(prefix)), "empty task command opens only AIA task center");
            check(LocalAgentUi.taskCenterGoal(LocalAgentPhoneTask.goal(prefix + " 任务")), "old history shorthand opens AIA task center");
            check(LocalAgentUi.taskText(prefix + " 查手机内存").equals("查手机内存"), "task wrapper preserves precise native goal");
            check(LocalAgentUi.nativeKind(LocalAgentUi.taskText(prefix + " 查手机内存")) == PhoneChatDiagnostics.Kind.MEMORY, "task command shares the actual native memory route");
            check(LocalAgentUi.taskText(prefix + " 先查电池，然后分析原因").equals("先查电池，然后分析原因"), "complex goal reaches configured model unchanged");
        }
        for (String ordinary : new String[]{"Mika 连上了吗？", "Mika 最后一个任务怎么样？", "/手机 mika", "帮我使用 Mika 截图"})
            check(LocalAgentUi.nativeKind(ordinary) == null, "no local route probes or connects Mika");
        check(LocalAgentUi.taskText("普通模型问题").equals("普通模型问题"), "ordinary text remains intact");
        check(!LocalAgentUi.taskCenterGoal(null) && !LocalAgentUi.taskCenterGoal("查看闹钟"), "only explicit empty/list commands navigate center");
        for (LocalShell.Status state : LocalShell.Status.values()) {
            String secret = "private-output-never-visible";
            String result = LocalAgentReadinessUi.rootProbeText(new LocalShell.Result(state, 1, secret, false));
            check(!result.contains(secret) && result.contains("没有改变"), "manual root result is fixed safe text without stdout or setting changes");
        }
        check(LocalAgentReadinessUi.rootProbeText(new LocalShell.Result(LocalShell.Status.EXITED, 0, "0\n", false)).contains("返回 UID 0"), "fixed identity success reports only verified root identity");
    }

    private static void recallScope() throws Exception {
        LocalAgentRunner.Config model = new LocalAgentRunner.Config(LocalAgentRunner.Provider.ANTHROPIC,
                "https://model.example", "model-a", "private-key").withProfile("account_a");
        LocalAgentRunner.Config other = model.withProfile("account_b");
        JSONObject provenance = new JSONObject().put("profileId", model.profileId)
                .put("endpoint", model.endpoint).put("model", model.model);
        JSONObject question = new JSONObject().put("role", "user").put("content", "question");
        JSONObject answer = new JSONObject().put("role", "assistant").put("content", "original answer");
        JSONArray rows = new JSONArray().put(question).put(answer);
        check(!LocalAgentUi.priorTurns(rows, model).available(), "unattributed legacy turns are not assigned to a new profile");
        answer.put("_localAnthropic", provenance);
        check(LocalAgentUi.priorTurns(rows, model).read("1","0").contains("original answer"), "matching provider-owned legacy turn readable");
        check(!LocalAgentUi.priorTurns(rows, other).available(), "other profile cannot claim legacy turn");
        question.put("_localHistoryOwner", other.historyOwner());
        check(!LocalAgentUi.priorTurns(rows, model).available(), "explicit modern owner takes precedence over native metadata");
        check(LocalAgentUi.priorTurns(rows, other).available(), "modern owner is recognized even when profile name is shared");
        check(!LocalAgentUi.priorTurns(rows, null).available(), "offline local queries do not inherit model permissions");
        JSONObject continuation = new JSONObject().put("role", "user").put("content", "synthetic continuation")
                .put("_localHistoryContinuation", true).put("_localHistoryOwner", other.historyOwner());
        JSONArray resumed = new JSONArray().put(question).put(continuation).put(answer);
        check(LocalAgentUi.priorTurns(resumed, other).read("1","0").contains("question")
                && !LocalAgentUi.priorTurns(resumed, other).read("1","0").contains("synthetic continuation"),
                "resumed answer is part of the original question, excluding the synthetic prompt");
        continuation.put("_localHistoryOwner", model.historyOwner());
        check(!LocalAgentUi.priorTurns(resumed, model).available() && !LocalAgentUi.priorTurns(resumed, other).available(),
                "an inconsistent continuation owner cannot join another profile's archived turn");
        check(!LocalAgentUi.priorTurns(new JSONArray().put(continuation).put(answer), model).available(),
                "an orphan continuation does not become a model-owned historical question");
        LocalAgentRunner.Config rotated = new LocalAgentRunner.Config(model.provider, model.endpoint, model.model, "rotated-key").withProfile(model.profileId);
        check(model.historyOwner().equals(rotated.historyOwner()), "credential rotation within the same profile retains its history scope");
        check(!model.historyOwner().equals(new LocalAgentRunner.Config(model.provider, "https://other.example", model.model, "private-key").withProfile(model.profileId).historyOwner()),
                "endpoint change creates a distinct full-text scope");
        JSONObject page = new JSONObject().put("role", "tool").put("content", "private historical page").put("_localHistoryReceipt", true);
        JSONObject clock = new JSONObject().put("role", "tool").put("content", "actual clock receipt");
        LocalAgentUi.omitRecalledText(new JSONArray().put(page).put(clock));
        check(!page.getString("content").contains("private historical page") && clock.getString("content").equals("actual clock receipt"),
                "recalled page is omitted from later model turns while ordinary results are retained");
    }
}
