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
import java.util.function.Supplier;

/** Named model configurations; saving and selecting are local operations, never a test request. */
final class LocalAgentModelProfilesUi {
    interface SheetFactory { DialogUi.Sheet create(String eyebrow, String title, String detail); }
    private final MainActivity activity;
    private final LocalAgentCredentials credentials;
    private final Runnable changed, openUsage;
    private final SheetFactory factory;
    private final List<DialogUi.Sheet> owned = new ArrayList<>();
    private final List<EditorRequests> editors = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    LocalAgentModelProfilesUi(MainActivity activity, Runnable changed, SheetFactory factory, Runnable openUsage) {
        this.activity = activity; this.credentials = new LocalAgentCredentials(activity);
        this.changed = changed; this.factory = factory; this.openUsage = openUsage;
    }
    void close() { for (EditorRequests editor : new ArrayList<>(editors)) editor.dispose(); for (DialogUi.Sheet sheet : new ArrayList<>(owned)) sheet.dismiss(); owned.clear(); }
    void open() { close(); manager(); }
    void openActiveEditor() {
        close();
        try { editor(credentials.snapshot().active(), false); }
        catch (Exception error) { unavailable(); }
    }
    private DialogUi.Sheet sheet(String title, String detail) {
        owned.removeIf(existing -> !existing.dialog.isShowing());
        DialogUi.Sheet created = factory.create("手机 Agent", title, detail); owned.add(created); return created;
    }
    private void unavailable() {
        DialogUi.Sheet sheet = sheet("模型配置暂不可读", "原加密数据已保留。请稍后重试；当前不会改用其他模型或账户。");
        sheet.setPrimary("重试", () -> { sheet.dismiss(); open(); }); sheet.setSecondary("关闭", sheet::dismiss); sheet.show();
    }
    private void manager() {
        final LocalAgentCredentials.Snapshot state;
        try { state = credentials.snapshot(); } catch (Exception error) { unavailable(); return; }
        DialogUi.Sheet sheet = sheet("模型配置", "最多保存 " + LocalAgentCredentials.MAX_PROFILES + " 项命名配置，名称、地址、模型和 API Key 均在本机加密。选用只影响后续发送；不会发起测试请求或改变已发任务。");
        sheet.content.addView(activity.popupUi.actionLink("模型分工", LocalAgentModelRolesUi.mainLabel(state, state.activeId) + "\n"
                + LocalAgentModelRolesUi.visionLabel(state, state.visionMode, state.visionProfileId, state.activeId),
                () -> roles(() -> { if (sheet.dialog.isShowing()) { sheet.dismiss(); manager(); } })));
        if (state.profiles.isEmpty()) sheet.content.addView(activity.popupUi.label("还没有模型配置。可先添加一项，手机本机查询仍可直接使用。"));
        else if (state.active() == null) sheet.content.addView(activity.popupUi.label("当前未选用模型。请选择一项后再自由对话。"));
        for (LocalAgentCredentials.Profile profile : state.profiles) {
            boolean selected = profile.id.equals(state.activeId);
            View row = activity.popupUi.actionLink(profile.name, (selected ? "当前使用 · " : "") + protocol(profile.config.provider) + " · " + profile.config.model
                    + "\n" + URI.create(profile.config.endpoint).getAuthority(), () -> { sheet.dismiss(); detail(profile); });
            row.setContentDescription("模型配置：" + profile.name + (selected ? "，当前使用" : "")); sheet.content.addView(row);
        }
        sheet.setPrimary("添加模型配置", () -> { sheet.dismiss(); editor(null, true); });
        sheet.setSecondary("关闭", sheet::dismiss); sheet.show();
    }
    private void detail(LocalAgentCredentials.Profile profile) {
        DialogUi.Sheet sheet = sheet(profile.name, protocol(profile.config.provider) + "\n模型：" + profile.config.model + "\n" + profile.config.endpoint + "\nAPI Key 已加密保存，不在此显示。");
        sheet.content.addView(activity.popupUi.actionLink("修改这项配置", "可改名称、协议、地址、模型或密钥", () -> { sheet.dismiss(); editor(profile, true); }));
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
    private void editor(LocalAgentCredentials.Profile profile, boolean fromManager) {
        final LocalAgentRunner.Config existing = profile == null ? null : profile.config;
        final boolean editingActive;
        try { editingActive = profile != null && profile.id.equals(credentials.snapshot().activeId); }
        catch (Exception error) { unavailable(); return; }
        DialogUi.Sheet sheet = sheet("模型设置", "选择服务实际使用的接口协议。自由对话和所选资料会发送到此服务；API Key 与配置内容使用 Android 密钥库加密。主模型及图片与 PDF 使用哪项配置，可在“模型分工”中选择。保存不会改变已发任务。");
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
        sheet.content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) { requests.dispose(); key.setText(""); }
        });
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
