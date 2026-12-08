package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/** Named model configurations; saving and selecting are local operations, never a test request. */
final class LocalAgentModelProfilesUi {
    interface SheetFactory { DialogUi.Sheet create(String eyebrow, String title, String detail); }
    private final MainActivity activity;
    private final LocalAgentCredentials credentials;
    private final Runnable changed, openUsage;
    private final SheetFactory factory;
    private final List<DialogUi.Sheet> owned = new ArrayList<>();

    LocalAgentModelProfilesUi(MainActivity activity, Runnable changed, SheetFactory factory, Runnable openUsage) {
        this.activity = activity; this.credentials = new LocalAgentCredentials(activity);
        this.changed = changed; this.factory = factory; this.openUsage = openUsage;
    }
    void close() { for (DialogUi.Sheet sheet : new ArrayList<>(owned)) sheet.dismiss(); owned.clear(); }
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
        DialogUi.Sheet confirm = sheet("删除“" + profile.name + "”？", "只清除这项加密模型配置。若它是当前配置，将清空当前选择，不会自动改用其他账户。已发送的任务和本机聊天记录保持原状。");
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
        DialogUi.Sheet sheet = sheet("模型设置", "选择服务实际使用的接口协议。自由对话和所选资料会发送到此服务；API Key 与配置内容使用 Android 密钥库加密。"
                + (editingActive ? "正在编辑当前配置，保存将用于后续发送，已发任务不变。" : "未勾选选用时，保存不会切换当前配置。"));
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
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        sheet.content.addView(activity.popupUi.label("服务地址")); sheet.content.addView(endpoint);
        sheet.content.addView(activity.popupUi.label("模型")); sheet.content.addView(model);
        sheet.content.addView(activity.popupUi.label("API Key")); sheet.content.addView(key);
        protocols.setOnCheckedChangeListener((group, id) -> { for (int i=0;i<choices.length;i++) if (choices[i].getId()==id) endpoint.setHint(hint(providers[i])); });
        CheckBox use = new CheckBox(activity); use.setText("保存后使用这个配置"); use.setContentDescription("保存后使用这个配置");
        use.setTextColor(AppPalette.read(activity).text); use.setButtonTintList(ColorStateList.valueOf(activity.popupUi.accentColor()));
        use.setChecked(profile == null || editingActive);
        if (!editingActive) sheet.content.addView(use);
        sheet.content.addView(activity.popupUi.actionLink("管理模型配置", "查看、切换或删除已保存的其他配置", () -> { key.setText(""); sheet.dismiss(); manager(); }));
        if (openUsage != null) sheet.content.addView(activity.popupUi.actionLink("模型用量", "查看本机记录的模型调用用量", () -> { key.setText(""); sheet.dismiss(); openUsage.run(); }));
        if (profile != null) sheet.content.addView(activity.popupUi.actionLink("清除模型凭据", "只删除这项配置，其他模型与聊天记录保留", () -> confirmDelete(profile, sheet, fromManager ? this::manager : null)));
        sheet.setPrimary("保存模型", () -> {
            try {
                LocalAgentRunner.Provider selected = providers[0];
                for (int i=0;i<choices.length;i++) if (choices[i].getId()==protocols.getCheckedRadioButtonId()) selected=providers[i];
                String entered = key.getText().toString().trim(), secret = entered.isEmpty() && existing != null ? existing.apiKey : entered;
                LocalAgentRunner.Config config = new LocalAgentRunner.Config(selected, endpoint.getText().toString().trim(), model.getText().toString().trim(), secret);
                if (entered.isEmpty() && existing != null && (selected != existing.provider || !URI.create(config.endpoint).getAuthority().equalsIgnoreCase(URI.create(existing.endpoint).getAuthority()))) {
                    sheet.setError("更换服务或协议后，请填写对应服务的 API Key。"); return;
                }
                credentials.saveProfile(profile == null ? null : profile.id, name.getText().toString(), config, use.isChecked());
                key.setText(""); sheet.dismiss(); changed.run(); if (fromManager) manager();
            } catch (IllegalArgumentException invalid) { sheet.setError(invalid.getMessage()); }
            catch (Exception error) { sheet.setError("无法加密保存模型配置，请重试。"); }
        });
        sheet.setSecondary("取消", () -> { key.setText(""); sheet.dismiss(); if (fromManager) manager(); }); sheet.show();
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
