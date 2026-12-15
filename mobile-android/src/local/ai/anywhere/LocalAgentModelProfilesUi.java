package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Named model configurations; saving and selecting are local operations, never a test request. */
final class LocalAgentModelProfilesUi {
    interface SheetFactory { DialogUi.Sheet create(String eyebrow, String title, String detail); }
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "local-agent-model-read"); thread.setDaemon(true); return thread;
    });
    private final MainActivity activity;
    private final LocalAgentCredentials credentials;
    private final Runnable changed, openUsage;
    private final SheetFactory factory;
    private final List<DialogUi.Sheet> owned = new ArrayList<>();
    private final List<EditorRequests> editors = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile DialogUi.Sheet reading;

    LocalAgentModelProfilesUi(MainActivity activity, Runnable changed, SheetFactory factory, Runnable openUsage) {
        this.activity = activity; this.credentials = new LocalAgentCredentials(activity);
        this.changed = changed; this.factory = factory; this.openUsage = openUsage;
    }
    void close() {
        reading = null;
        for (EditorRequests editor : new ArrayList<>(editors)) editor.dispose();
        for (DialogUi.Sheet sheet : new ArrayList<>(owned)) sheet.dismiss();
        owned.clear();
    }
    void open() {
        for (DialogUi.Sheet sheet : owned) if (sheet.dialog.isShowing()) return;
        manager();
    }
    void openActiveEditor() {
        close();
        final LocalAgentCredentials.Snapshot state;
        try { state = credentials.snapshot(); } catch (Exception error) { unavailable(); return; }
        LocalAgentCredentials.Profile active = state.active();
        if (active == null ? activity.localAgentRelay.isConnected() : active.config.isRelay()) {
            manager(state);
        } else {
            editor(active, false, active != null);
        }
    }

    void openRelayPicker() {
        close();
        relayPicker();
    }
    private DialogUi.Sheet sheet(String title, String detail) {
        owned.removeIf(existing -> !existing.dialog.isShowing());
        DialogUi.Sheet created = factory.create("手机 Agent", title, detail);
        owned.add(created);
        onDetach(created, () -> {
            if (reading == created) reading = null;
            owned.remove(created);
        });
        return created;
    }
    // The factory already owns the dialog's dismiss listener. Do not replace it.
    private static void onDetach(DialogUi.Sheet sheet, Runnable action) {
        sheet.content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) { action.run(); }
        });
    }
    // Each read belongs to a single visible sheet. Never cache decrypted profiles between openings.
    private void readProfiles(DialogUi.Sheet owner, Consumer<LocalAgentCredentials.Snapshot> ready) {
        reading = owner;
        READER.execute(() -> {
            if (reading != owner) return;
            LocalAgentCredentials.Snapshot state;
            try { state = credentials.snapshot(); } catch (Exception error) { state = null; }
            if (reading != owner) return;
            LocalAgentCredentials.Snapshot result = state;
            handler.post(() -> {
                if (reading != owner) return;
                reading = null;
                if (owner.dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed()) ready.accept(result);
            });
        });
    }
    private void unavailable() {
        DialogUi.Sheet sheet = sheet("模型配置暂不可读", "原加密数据已保留。请稍后重试；当前不会改用其他模型或账户。");
        sheet.setPrimary("重试", () -> { sheet.dismiss(); open(); }); sheet.setSecondary("关闭", sheet::dismiss); sheet.show();
    }
    private void manager() { manager(null); }
    private void manager(LocalAgentCredentials.Snapshot initial) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        DialogUi.Sheet sheet = sheet("模型配置", "选择用于手机 Agent 对话的模型，也可为图片和 PDF 指定单独的模型。");
        sheet.setPrimary("添加自定义 API", () -> { sheet.dismiss(); editor(null, true, false); });
        sheet.setSecondary("关闭", sheet::dismiss);
        if (initial != null) {
            populateManager(sheet, initial);
            sheet.show();
            return;
        }
        TextView loading = activity.popupUi.label("正在读取模型配置…");
        sheet.content.addView(loading);
        sheet.show();
        readProfiles(sheet, state -> {
            if (state == null) { sheet.dismiss(); unavailable(); return; }
            sheet.content.removeView(loading);
            populateManager(sheet, state);
        });
    }
    private void populateManager(DialogUi.Sheet sheet, LocalAgentCredentials.Snapshot state) {
        String relaySubtitle = activity.localAgentRelay.isConnected()
                ? "电脑上的 Codex、agy 和服务器已启用的模型 API"
                : "连接并登录 AI Anywhere 服务器后，可一键选用线上模型";
        sheet.content.addView(activity.popupUi.actionLink("AI Anywhere 模型通道", relaySubtitle, () -> {
            sheet.dismiss();
            relayPicker();
        }));
        sheet.content.addView(activity.popupUi.actionLink("模型分工", LocalAgentModelRolesUi.mainLabel(state, state.activeId) + "\n"
                + LocalAgentModelRolesUi.visionLabel(state, state.visionMode, state.visionProfileId, state.activeId),
                () -> roles(() -> { if (sheet.dialog.isShowing()) { sheet.dismiss(); manager(); } })));
        if (state.profiles.isEmpty()) sheet.content.addView(activity.popupUi.label("还没有已保存的模型。请从模型通道选择，或添加自定义 API。"));
        else if (state.active() == null) sheet.content.addView(activity.popupUi.label("当前未选用模型。请选择一项后再自由对话。"));
        for (LocalAgentCredentials.Profile profile : state.profiles) {
            boolean selected = profile.id.equals(state.activeId);
            String summary = profile.config.isRelay()
                    ? (selected ? "当前使用 · " : "") + relaySource(profile.config) + " · " + profile.config.model
                        + "\n" + URI.create(profile.config.endpoint).getAuthority()
                    : (selected ? "当前使用 · " : "") + protocol(profile.config.provider) + " · " + profile.config.model
                        + "\n" + URI.create(profile.config.endpoint).getAuthority();
            View row = activity.popupUi.actionLink(profile.name, summary, () -> { sheet.dismiss(); detail(profile, selected); });
            row.setContentDescription("模型配置：" + profile.name + (selected ? "，当前使用" : "")); sheet.content.addView(row);
        }
    }
    private void relayPicker() {
        if (!activity.localAgentRelay.isConnected()) {
            DialogUi.Sheet login = sheet("尚未登录 AI Anywhere",
                    "连接团队服务器并登录后，可选用已授权电脑的 Codex、agy 或服务器模型 API。");
            login.setPrimary("去连接服务器", () -> { login.dismiss(); activity.connection(); });
            login.setSecondary("手动填写 API", () -> { login.dismiss(); editor(null, true, false); });
            login.show();
            return;
        }
        DialogUi.Sheet picker = sheet("AI Anywhere 模型通道", "选择后立即保存并用于手机 Agent 对话。");
        EditText search = activity.popupUi.field("搜索渠道或模型名称", "", false);
        search.setContentDescription("搜索 AI Anywhere 模型");
        search.setVisibility(View.GONE);
        picker.content.addView(search);
        TextView status = activity.popupUi.label("正在从 AI Anywhere 服务端读取可用模型…");
        picker.content.addView(status);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        picker.content.addView(list);
        RelaySection computers = new RelaySection(list, "电脑上的 Codex 和 agy",
                "没有可用的电脑模型。请确认电脑连接器已更新、在线，并已在电脑上登录模型。");
        RelaySection servers = new RelaySection(list, "服务器 API", "可在网页「工作台 → 模型 API」启用渠道后刷新。");
        TextView noMatch = activity.popupUi.label("没有匹配的模型，请清空搜索词重试。");
        list.addView(noMatch);
        Runnable filter = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            int matches = computers.filter(query) + servers.filter(query);
            noMatch.setVisibility(!query.isEmpty() && matches == 0 ? View.VISIBLE : View.GONE);
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            public void afterTextChanged(Editable s) {}
        });
        Runnable fetch = () -> {
            if (!picker.dialog.isShowing()) return;
            picker.setError(null);
            list.setVisibility(View.GONE);
            computers.rows.removeAllViews();
            servers.rows.removeAllViews();
            search.setVisibility(View.GONE);
            picker.setBusy(true, "正在刷新…");
            status.setText("正在从 AI Anywhere 服务端读取可用模型…");
            activity.localAgentRelay.listModels(new LocalAgentRelay.ModelsListener() {
                public void onModels(String origin, List<LocalAgentRelay.ModelOption> options) {
                    handler.post(() -> {
                        if (!picker.dialog.isShowing()) return;
                        readProfiles(picker, state -> {
                            picker.setBusy(false, null);
                            addRelayCards(picker, origin, options, computers, servers, state == null ? null : state.active());
                            search.setVisibility(options.size() > 6 || search.length() > 0 ? View.VISIBLE : View.GONE);
                            status.setText("已连接 " + URI.create(origin).getAuthority() + " · " + options.size() + " 个模型");
                            filter.run();
                            list.setVisibility(View.VISIBLE);
                        });
                    });
                }
                public void onError(String message) {
                    handler.post(() -> {
                        if (!picker.dialog.isShowing()) return;
                        picker.setBusy(false, null);
                        status.setText("未能读取模型列表。");
                        picker.setError(message);
                    });
                }
            });
        };
        picker.setPrimary("刷新列表", fetch);
        picker.setSecondary("返回", () -> { picker.dismiss(); manager(); });
        picker.show();
        fetch.run();
    }

    private void addRelayCards(DialogUi.Sheet picker, String origin, List<LocalAgentRelay.ModelOption> options,
                               RelaySection computers, RelaySection servers, LocalAgentCredentials.Profile currentActive) {
        for (LocalAgentRelay.ModelOption option : options) {
            boolean computer = option.computer();
            boolean active = false;
            if (currentActive != null && currentActive.config.isRelay()) {
                active = option.channelId.equals(currentActive.config.relayChannelId())
                        && option.model.equals(currentActive.config.model)
                        && origin.equalsIgnoreCase(currentActive.config.relayOrigin());
            }
            String title = option.channelName + " · " + option.model;
            String subtitle = (active ? "当前使用 · " : "") + (computer
                    ? ("antigravity".equals(option.provider) ? "agy" : "Codex") + (option.online ? " · 在线" : " · 电脑离线")
                    : protocol(option.protocol));
            View card = activity.popupUi.actionCard(title, subtitle, active, () -> {
                if (!picker.dialog.isShowing()) return;
                try {
                    activateRelayOption(origin, option);
                    picker.dismiss();
                    changed.run();
                    activity.notice("手机 Agent 已切换为 AI Anywhere：" + option.model);
                } catch (IllegalArgumentException invalid) {
                    picker.setError(invalid.getMessage());
                } catch (Exception saveError) {
                    picker.setError("无法保存所选 AI Anywhere 模型，请重试。");
                }
            });
            card.setEnabled(option.online);
            if (!option.online) card.setAlpha(0.65f);
            String terms = option.channelName + " " + option.model + " " + option.provider;
            card.setTag(terms.toLowerCase(Locale.ROOT));
            (computer ? computers : servers).rows.addView(card);
        }
    }

    private final class RelaySection {
        final TextView heading, empty;
        final LinearLayout rows = new LinearLayout(activity);

        RelaySection(LinearLayout parent, String title, String hint) {
            heading = activity.popupUi.label(title);
            empty = activity.popupUi.label(hint);
            rows.setOrientation(LinearLayout.VERTICAL);
            parent.addView(heading);
            parent.addView(empty);
            parent.addView(rows);
        }

        int filter(String query) {
            int shown = 0;
            for (int i = 0; i < rows.getChildCount(); i++) {
                View row = rows.getChildAt(i);
                boolean matches = ((String) row.getTag()).contains(query);
                row.setVisibility(matches ? View.VISIBLE : View.GONE);
                if (matches) shown++;
            }
            boolean showHint = query.isEmpty() && rows.getChildCount() == 0;
            empty.setVisibility(showHint ? View.VISIBLE : View.GONE);
            heading.setVisibility(shown > 0 || showHint ? View.VISIBLE : View.GONE);
            return shown;
        }
    }

    private void activateRelayOption(String relayOrigin, LocalAgentRelay.ModelOption option) throws Exception {
        LocalAgentRunner.Config config = LocalAgentRunner.Config.forRelay(option.protocol, relayOrigin, option.channelId, option.model);
        LocalAgentCredentials.Snapshot state = credentials.snapshot();
        for (LocalAgentCredentials.Profile existing : state.profiles) {
            if (existing.config.isRelay()
                    && existing.config.endpoint.equals(config.endpoint)
                    && existing.config.model.equals(config.model)
                    && existing.config.provider == config.provider) {
                credentials.select(existing.id);
                return;
            }
        }
        String baseName = "AI Anywhere · " + option.channelName;
        if (option.model != null && !option.model.isEmpty() && !option.channelName.equalsIgnoreCase(option.model)) {
            String candidate = option.channelName + " · " + option.model;
            baseName = candidate.length() <= LocalAgentCredentials.MAX_NAME ? candidate : baseName;
        }
        String uniqueName = uniqueProfileName(state, baseName);
        credentials.saveProfile(null, uniqueName, config, true);
    }

    private static String uniqueProfileName(LocalAgentCredentials.Snapshot state, String rawBase) {
        String base = rawBase.trim();
        if (base.isEmpty()) base = "AI Anywhere";
        if (base.length() > LocalAgentCredentials.MAX_NAME) base = base.substring(0, LocalAgentCredentials.MAX_NAME).trim();
        String candidate = base;
        for (int n = 2; n <= 32; n++) {
            boolean collision = false;
            for (LocalAgentCredentials.Profile profile : state.profiles) {
                if (profile.name.equalsIgnoreCase(candidate)) { collision = true; break; }
            }
            if (!collision) return candidate;
            String suffix = " " + n;
            int maxBase = Math.max(1, LocalAgentCredentials.MAX_NAME - suffix.length());
            candidate = (base.length() > maxBase ? base.substring(0, maxBase).trim() : base) + suffix;
        }
        return base;
    }

    private void detail(LocalAgentCredentials.Profile profile, boolean selected) {
        boolean relay = profile.config.isRelay();
        String description = relay
                ? relaySource(profile.config) + " · " + protocol(profile.config.provider)
                    + "\n模型：" + profile.config.model
                    + "\n服务器：" + profile.config.relayOrigin()
                    + "\n通过已登录的 AI Anywhere 账号连接。"
                : protocol(profile.config.provider) + "\n模型：" + profile.config.model
                    + "\n" + profile.config.endpoint + "\nAPI Key 已加密保存，不在此显示。";
        DialogUi.Sheet sheet = sheet(profile.name, description);
        if (relay) {
            final TextView probeStatus = activity.popupUi.label("");
            probeStatus.setVisibility(View.GONE);
            final LocalAgentRunner.Call[] activeProbe = { null };
            sheet.content.addView(activity.popupUi.actionLink("测试这个中继模型", "验证当前 AI Anywhere 中继对话与工具调用往返", () -> {
                if (activeProbe[0] != null) return;
                probeStatus.setVisibility(View.VISIBLE);
                probeStatus.setText("正在通过 AI Anywhere 中继测试模型…");
                activeProbe[0] = new LocalAgentModelProbe(activity).start(profile.config, message -> handler.post(() -> {
                    activeProbe[0] = null;
                    if (sheet.dialog.isShowing()) probeStatus.setText(message);
                }));
            }));
            sheet.content.addView(probeStatus);
            sheet.content.addView(activity.popupUi.actionLink("切换其他 AI Anywhere 模型", "从当前服务器选择其他已启用的渠道或模型", () -> {
                if (activeProbe[0] != null) activeProbe[0].cancel();
                sheet.dismiss();
                relayPicker();
            }));
            onDetach(sheet, () -> { if (activeProbe[0] != null) activeProbe[0].cancel(); });
        } else {
            sheet.content.addView(activity.popupUi.actionLink("修改这项配置", "可改名称、协议、地址、模型或密钥", () -> { sheet.dismiss(); editor(profile, true, selected); }));
        }
        sheet.content.addView(activity.popupUi.actionLink("删除这项配置", "只删除这项；其他配置和聊天记录保留", () -> confirmDelete(profile, sheet, this::manager)));
        sheet.setPrimary("使用这个配置", () -> {
            try { credentials.select(profile.id); sheet.dismiss(); changed.run(); manager(); }
            catch (IllegalArgumentException invalid) { sheet.setError(invalid.getMessage()); }
            catch (Exception error) { sheet.setError("模型选择未能保存，请重试。"); }
        });
        sheet.setSecondary("返回列表", () -> { sheet.dismiss(); manager(); }); sheet.show();
    }
    private void confirmDelete(LocalAgentCredentials.Profile profile, DialogUi.Sheet parent, Runnable after) {
        DialogUi.Sheet confirm = sheet("删除“" + profile.name + "”？", "只清除这项加密模型配置。若它是主模型，将清空主模型选择；若它被指定为图片与 PDF 的独立配置，会关闭图片与 PDF，不会自动改用其他账户。已发送的任务和本机聊天记录保持原状。");
        confirm.setPrimary("删除配置", () -> {
            try { credentials.delete(profile.id); confirm.dismiss(); parent.dismiss(); changed.run(); if (after != null) after.run(); }
            catch (IllegalArgumentException invalid) { confirm.setError(invalid.getMessage()); }
            catch (Exception error) { confirm.setError("配置删除尚未完成，请重试。"); }
        });
        confirm.setSecondary("保留配置", confirm::dismiss); confirm.show();
    }
    private void editor(LocalAgentCredentials.Profile profile, boolean fromManager, boolean editingActive) {
        final LocalAgentRunner.Config existing = profile == null ? null : profile.config;
        DialogUi.Sheet sheet = sheet("模型设置", "可从 AI Anywhere 选择模型，也可填写第三方模型接口。自定义配置在手机上加密保存。");
        sheet.content.addView(activity.popupUi.actionLink("AI Anywhere 模型通道",
                activity.localAgentRelay.isConnected() ? "选择电脑上的 Codex、agy 或服务器 API" : "登录 AI Anywhere 后即可选用",
                () -> { sheet.dismiss(); relayPicker(); }));
        EditText name = activity.popupUi.field("配置名称", profile == null ? "" : profile.name, false);
        name.setContentDescription("模型配置名称"); name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LocalAgentCredentials.MAX_NAME)});
        sheet.content.addView(activity.popupUi.label("配置名称")); sheet.content.addView(name);
        RadioGroup protocols = new RadioGroup(activity);
        LocalAgentRunner.Provider[] providers = {LocalAgentRunner.Provider.OPENAI_COMPATIBLE, LocalAgentRunner.Provider.OPENAI_RESPONSES,
                LocalAgentRunner.Provider.ANTHROPIC, LocalAgentRunner.Provider.GEMINI};
        RadioButton[] choices = new RadioButton[providers.length];
        for (int i = 0; i < providers.length; i++) {
            RadioButton button = new RadioButton(activity); button.setId(View.generateViewId()); button.setText(protocol(providers[i]));
            button.setTextColor(AppPalette.read(activity).text); button.setButtonTintList(ColorStateList.valueOf(activity.popupUi.accentColor()));
            choices[i] = button; protocols.addView(button);
            if ((existing == null && i == 0) || (existing != null && existing.provider == providers[i])) protocols.check(button.getId());
        }
        sheet.content.addView(activity.popupUi.label("接口协议")); sheet.content.addView(protocols);
        EditText endpoint = activity.popupUi.field(hint(existing == null ? providers[0] : existing.provider), existing == null ? "" : existing.endpoint, false);
        EditText model = activity.popupUi.field("模型 ID", existing == null ? "" : existing.model, false);
        EditText key = activity.popupUi.field(existing == null ? "API Key" : "留空保留已保存的 API Key", "", false);
        endpoint.setContentDescription("模型服务地址"); model.setContentDescription("模型 ID"); key.setContentDescription("模型 API Key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        sheet.content.addView(activity.popupUi.label("服务地址")); sheet.content.addView(endpoint);
        sheet.content.addView(activity.popupUi.label("模型")); sheet.content.addView(model);
        sheet.content.addView(activity.popupUi.label("API Key")); sheet.content.addView(key);
        Supplier<LocalAgentRunner.Provider> selectedProvider = () -> {
            for (int i=0;i<choices.length;i++) if (choices[i].getId()==protocols.getCheckedRadioButtonId()) return providers[i];
            return providers[0];
        };
        EditorRequests requests = new EditorRequests(sheet, existing, selectedProvider, endpoint, model, key);
        editors.add(requests);
        protocols.setOnCheckedChangeListener((group, id) -> { endpoint.setHint(hint(selectedProvider.get())); requests.changed(); });
        sheet.content.addView(activity.popupUi.actionLink("从服务获取模型", "用当前协议、地址和密钥查询目录。选中只回填模型 ID，仍需保存；也可以继续手填自定义名称。", requests::openCatalog));
        sheet.content.addView(activity.popupUi.label("测试模型会向当前服务发送独立测试消息，最多 2 次请求，可能计费；不会携带聊天、调用设备工具或自动保存配置。"));
        requests.testButton = activity.popupUi.actionLink("测试模型", "检查当前模型实际返回的文字和工具往返结果", requests::test);
        sheet.content.addView(requests.testButton);
        requests.testStatus = activity.popupUi.label(""); requests.testStatus.setVisibility(View.GONE); sheet.content.addView(requests.testStatus);
        requests.cancelTestButton = activity.popupUi.actionLink("取消模型测试", "保留编辑内容，不继续请求", requests::cancelTest);
        requests.cancelTestButton.setVisibility(View.GONE); sheet.content.addView(requests.cancelTestButton);
        TextWatcher invalidate = new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) { requests.changed(); }
            public void afterTextChanged(Editable text) {}
        };
        endpoint.addTextChangedListener(invalidate); model.addTextChangedListener(invalidate); key.addTextChangedListener(invalidate);
        onDetach(sheet, () -> { requests.dispose(); key.setText(""); });
        CheckBox use = new CheckBox(activity); use.setText("保存后使用这个配置"); use.setContentDescription("保存后使用这个配置");
        use.setTextColor(AppPalette.read(activity).text); use.setButtonTintList(ColorStateList.valueOf(activity.popupUi.accentColor()));
        use.setChecked(profile == null || editingActive);
        sheet.content.addView(use); use.setVisibility(editingActive ? View.GONE : View.VISIBLE);
        TextView roleNote = activity.popupUi.label(editingActive ? "正在编辑主模型配置。保存后用于后续发送。" : "勾选“保存后使用”才会把这项配置设为主模型。");
        sheet.content.addView(roleNote);
        sheet.content.addView(activity.popupUi.actionLink("模型分工", "选择主模型，以及图片与 PDF 使用的已保存配置；保留当前编辑内容", () -> {
            requests.changed();
            roles(() -> {
                if (!sheet.dialog.isShowing()) return;
                try {
                    boolean nowActive = profile != null && profile.id.equals(credentials.snapshot().activeId);
                    use.setChecked(nowActive); use.setVisibility(nowActive ? View.GONE : View.VISIBLE);
                    roleNote.setText(nowActive ? "正在编辑主模型配置。保存后用于后续发送。" : "分工已更新。保存这项配置不会切换主模型，除非重新勾选“保存后使用”。");
                } catch (Exception error) { sheet.setError("分工已保存，但当前模型状态暂不可读。请关闭后重新打开设置。"); sheet.setPrimaryEnabled(false); }
            });
        }));
        sheet.content.addView(activity.popupUi.actionLink("管理模型配置", "查看、切换或删除已保存的其他配置", () -> { key.setText(""); sheet.dismiss(); manager(); }));
        if (openUsage != null) sheet.content.addView(activity.popupUi.actionLink("模型用量", "查看本机记录的模型调用用量", () -> { key.setText(""); sheet.dismiss(); openUsage.run(); }));
        if (profile != null) sheet.content.addView(activity.popupUi.actionLink("清除模型凭据", "只删除这项配置，其他模型与聊天记录保留", () -> confirmDelete(profile, sheet, fromManager ? this::manager : null)));
        sheet.setPrimary("保存模型", () -> {
            try {
                requests.changed();
                LocalAgentRunner.Config config = requests.config();
                credentials.saveProfile(profile == null ? null : profile.id, name.getText().toString(), config, use.isChecked());
                key.setText(""); sheet.dismiss(); changed.run(); if (fromManager) manager();
            } catch (IllegalArgumentException invalid) { sheet.setError(invalid.getMessage()); }
            catch (Exception error) { sheet.setError("无法加密保存模型配置，请重试。"); }
        });
        sheet.setSecondary("取消", () -> { key.setText(""); sheet.dismiss(); if (fromManager) manager(); }); sheet.show();
    }

    private void roles(Runnable saved) {
        new LocalAgentModelRolesUi(activity, credentials, (eyebrow, title, detail) -> sheet(title, detail), changed).open(saved);
    }

    /** A blank key may reuse only the same saved provider and authority, before any network request. */
    static String editorKey(LocalAgentRunner.Provider provider, String endpoint, String entered, LocalAgentRunner.Config existing) {
        String secret = entered.trim();
        if (!secret.isEmpty() || existing == null) return secret;
        final URI address;
        try { address = URI.create(endpoint.trim()); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("模型地址格式无效。"); }
        if (provider != existing.provider || address.getAuthority() == null
                || !address.getAuthority().equalsIgnoreCase(URI.create(existing.endpoint).getAuthority()))
            throw new IllegalArgumentException("更换服务或协议后，请填写对应服务的 API Key。");
        return existing.apiKey;
    }

    static String selectedModelEndpoint(LocalAgentRunner.Provider provider, String endpoint, String model) {
        String address = endpoint.trim();
        if (provider != LocalAgentRunner.Provider.GEMINI || !address.endsWith(":generateContent")) return address;
        int boundary = address.lastIndexOf("/models/");
        if (boundary < 0) return address;
        String id = model.startsWith("models/") ? model.substring(7) : model;
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,199}")) throw new IllegalArgumentException("Gemini 模型名称无效。");
        return address.substring(0, boundary) + "/models/" + id + ":generateContent";
    }

    private final class EditorRequests {
        final DialogUi.Sheet editor;
        final LocalAgentRunner.Config existing;
        final Supplier<LocalAgentRunner.Provider> provider;
        final EditText endpoint, model, key;
        View testButton, cancelTestButton;
        TextView testStatus;
        CatalogPicker picker;
        LocalAgentRunner.Call probe;
        long revision;
        boolean disposed;

        EditorRequests(DialogUi.Sheet editor, LocalAgentRunner.Config existing, Supplier<LocalAgentRunner.Provider> provider,
                       EditText endpoint, EditText model, EditText key) {
            this.editor = editor; this.existing = existing; this.provider = provider;
            this.endpoint = endpoint; this.model = model; this.key = key;
        }
        boolean live() { return !disposed && editor.dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed(); }
        String secret() { return editorKey(provider.get(), endpoint.getText().toString(), key.getText().toString(), existing); }
        LocalAgentRunner.Config config() {
            return new LocalAgentRunner.Config(provider.get(), endpoint.getText().toString(), model.getText().toString(), secret());
        }
        void changed() {
            revision++;
            if (picker != null) picker.close();
            if (probe != null) { probe.cancel(); probe = null; }
            if (testStatus != null) { testStatus.setText(""); testStatus.setVisibility(View.GONE); }
            testBusy(false);
        }
        void dispose() { if (disposed) return; disposed = true; changed(); editors.remove(this); }
        void testBusy(boolean busy) {
            if (testButton != null) testButton.setEnabled(!busy);
            if (cancelTestButton != null) cancelTestButton.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
        void cancelTest() {
            if (probe == null) return;
            changed(); testStatus.setText("已取消模型测试，编辑内容已保留。"); testStatus.setVisibility(View.VISIBLE);
        }
        void test() {
            if (!live() || probe != null) return;
            try {
                LocalAgentRunner.Config config = config(); changed(); long request = revision;
                editor.setError(null); testBusy(true); testStatus.setVisibility(View.VISIBLE); testStatus.setText("正在测试当前模型…");
                probe = new LocalAgentModelProbe(activity).start(config, message -> handler.post(() -> {
                    if (!live() || revision != request) return;
                    probe = null; testBusy(false); testStatus.setText(message);
                }));
            } catch (IllegalArgumentException invalid) { testBusy(false); editor.setError(invalid.getMessage()); }
        }
        void openCatalog() {
            if (!live() || picker != null) return;
            try {
                LocalAgentModelCatalog client = new LocalAgentModelCatalog(provider.get(), endpoint.getText().toString(), secret());
                changed(); editor.setError(null); picker = new CatalogPicker(this, client); picker.open();
            } catch (IllegalArgumentException invalid) { editor.setError(invalid.getMessage()); }
        }
    }

    private final class CatalogPicker {
        static final int DISPLAY_BATCH = 50;
        final EditorRequests owner;
        final LocalAgentModelCatalog client;
        final LinkedHashMap<String, LocalAgentModelCatalog.Model> models = new LinkedHashMap<>();
        DialogUi.Sheet view;
        EditText search;
        LinearLayout rows;
        TextView status;
        View showMore;
        LocalAgentModelCatalog.Call call;
        String next = "", notice = "";
        long generation;
        int displayLimit = DISPLAY_BATCH;
        boolean closed;

        CatalogPicker(EditorRequests owner, LocalAgentModelCatalog client) { this.owner = owner; this.client = client; }
        boolean live() { return !closed && owner.live() && owner.picker == this && view.dialog.isShowing(); }
        void open() {
            view = sheet("选择模型", "目录来自当前编辑的服务和密钥。只搜索已加载的条目，未列出不代表不能手填；选中后还需点“保存模型”。");
            search = activity.popupUi.field("搜索已加载模型", "", false); search.setContentDescription("搜索已加载模型"); view.content.addView(search);
            status = activity.popupUi.label("正在获取模型…"); view.content.addView(status);
            showMore = activity.popupUi.actionLink("显示更多已加载模型", "每次展开 50 项，不再次请求服务", () -> {
                if (!live()) return;
                displayLimit += DISPLAY_BATCH; render();
            });
            showMore.setVisibility(View.GONE); view.content.addView(showMore);
            rows = new LinearLayout(activity); rows.setOrientation(LinearLayout.VERTICAL); view.content.addView(rows);
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) { displayLimit = DISPLAY_BATCH; render(); }
                public void afterTextChanged(Editable s) {}
            });
            view.content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View v) {}
                public void onViewDetachedFromWindow(View v) { close(); }
            });
            view.setPrimary("加载下一页", () -> load(next)); view.setPrimaryEnabled(false);
            view.setSecondary("关闭", this::close); view.show(); load("");
        }
        void load(String cursor) {
            if (!live() || call != null) return;
            long request = ++generation; view.setError(null); view.setBusy(true, "正在获取模型…");
            call = client.load(cursor, new LocalAgentModelCatalog.Listener() {
                public void onComplete(LocalAgentModelCatalog.Page page) { handler.post(() -> {
                    if (!live() || generation != request) return;
                    call = null; next = page.nextCursor; notice = page.notice;
                    for (LocalAgentModelCatalog.Model model : page.models) models.put(model.id, model);
                    view.setBusy(false, null); view.setPrimary("加载下一页", () -> load(next)); view.setPrimaryEnabled(!next.isEmpty()); render();
                }); }
                public void onError(LocalAgentRunner.Failure failure) { handler.post(() -> {
                    if (!live() || generation != request) return;
                    call = null; view.setBusy(false, null); view.setPrimary("重试获取模型", () -> load(cursor)); view.setPrimaryEnabled(true);
                    view.setError(failure.message); render();
                }); }
            });
        }
        void render() {
            if (closed || rows == null) return;
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT); int matched = 0, shown = 0; rows.removeAllViews();
            for (LocalAgentModelCatalog.Model model : models.values()) {
                if (!model.id.toLowerCase(Locale.ROOT).contains(query) && !model.label.toLowerCase(Locale.ROOT).contains(query)) continue;
                matched++;
                if (shown >= displayLimit) continue;
                shown++;
                View row = activity.popupUi.actionLink(model.id, model.label.equals(model.id) ? null : model.label, () -> {
                    if (!live()) return;
                    try {
                        String address = selectedModelEndpoint(owner.provider.get(), owner.endpoint.getText().toString(), model.id);
                        close(); owner.endpoint.setText(address); owner.model.setText(model.id); owner.model.setSelection(owner.model.length());
                        owner.editor.setError(null);
                    } catch (IllegalArgumentException invalid) { view.setError(invalid.getMessage()); }
                });
                row.setContentDescription("选择模型：" + model.id); rows.addView(row);
            }
            showMore.setVisibility(matched > shown ? View.VISIBLE : View.GONE);
            status.setText("已加载 " + models.size() + " 个模型 · 当前匹配 " + matched + " · 已显示 " + shown + (next.isEmpty() ? "" : " · 还有下一页")
                    + (notice.isEmpty() ? "" : "\n" + notice));
            if (shown == 0) rows.addView(activity.popupUi.label(models.isEmpty() ? "尚无可选条目。目录不可用时仍可返回手填模型 ID。" : "已加载条目中没有匹配模型。可以清空搜索或加载下一页。"));
        }
        void close() {
            if (closed) return; closed = true; generation++;
            if (call != null) { call.cancel(); call = null; }
            if (owner.picker == this) owner.picker = null;
            if (view != null) view.dismiss();
        }
    }
    private static String relaySource(LocalAgentRunner.Config config) {
        return config.isComputerModel() ? "电脑模型" : "服务器 API";
    }

    private static String protocol(LocalAgentRunner.Provider provider) {
        switch (provider) {
            case ANTHROPIC: return "Anthropic 原生";
            case GEMINI: return "Gemini 原生";
            case OPENAI_RESPONSES: return "OpenAI Responses";
            default: return "OpenAI 兼容";
        }
    }
    private static String hint(LocalAgentRunner.Provider provider) {
        switch (provider) {
            case ANTHROPIC: return "https://api.anthropic.com/v1/messages";
            case GEMINI: return "https://generativelanguage.googleapis.com";
            case OPENAI_RESPONSES: return "https://api.openai.com/v1/responses";
            default: return "https://example.com/v1/chat/completions";
        }
    }
}
