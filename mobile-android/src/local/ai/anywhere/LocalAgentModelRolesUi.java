package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.view.View;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

/** Explicit role selection references existing encrypted profiles; it never copies their keys. */
final class LocalAgentModelRolesUi {
    private final MainActivity activity;
    private final LocalAgentCredentials credentials;
    private final LocalAgentModelProfilesUi.SheetFactory sheets;
    private final Runnable changed;

    LocalAgentModelRolesUi(MainActivity activity, LocalAgentCredentials credentials,
            LocalAgentModelProfilesUi.SheetFactory sheets, Runnable changed) {
        this.activity = activity; this.credentials = credentials; this.sheets = sheets; this.changed = changed;
    }

    void open(Runnable saved) {
        final LocalAgentCredentials.Snapshot state;
        try { state = credentials.snapshot(); }
        catch (Exception error) {
            DialogUi.Sheet failed = sheets.create("手机 Agent", "模型分工暂不可读", "已有配置没有改变。请稍后重试，不会自动改用其他模型或账户。");
            failed.setPrimary("重试", () -> { failed.dismiss(); open(saved); }); failed.setSecondary("关闭", failed::dismiss); failed.show(); return;
        }
        DialogUi.Sheet sheet = sheets.create("手机 Agent", "模型分工",
                "选择电脑上的 Codex 或 agy 后，图片和扫描 PDF 也发给这台电脑。其他主模型可使用独立的图片配置。");
        Selection selected = new Selection(state);
        TextView main = activity.popupUi.label(""); main.setContentDescription("主模型分工状态"); sheet.content.addView(main);
        TextView vision = activity.popupUi.label(""); vision.setContentDescription("图片与 PDF 分工状态");
        Runnable render = () -> { main.setText(mainLabel(state, selected.mainId)); vision.setText(visionLabel(state, selected.mode, selected.visionId, selected.mainId)); };
        sheet.content.addView(activity.popupUi.actionLink("选择主模型", "选择已保存的配置，也可暂不设置", () -> choose(sheet, state, selected, false, render)));
        sheet.content.addView(activity.popupUi.label("图片与 PDF"));
        RadioGroup modes = new RadioGroup(activity);
        LocalAgentCredentials.VisionMode[] values = {LocalAgentCredentials.VisionMode.FOLLOW_MAIN, LocalAgentCredentials.VisionMode.PROFILE, LocalAgentCredentials.VisionMode.OFF};
        String[] labels = {"使用主模型", "使用独立配置", "关闭图片与 PDF"};
        RadioButton[] buttons = new RadioButton[values.length];
        for (int i = 0; i < values.length; i++) {
            RadioButton button = new RadioButton(activity); button.setId(View.generateViewId()); button.setText(labels[i]);
            button.setTextColor(AppPalette.read(activity).text); button.setButtonTintList(ColorStateList.valueOf(activity.popupUi.accentColor()));
            buttons[i] = button; modes.addView(button); if (selected.mode == values[i]) modes.check(button.getId());
        }
        sheet.content.addView(modes); sheet.content.addView(vision);
        View chooseVision = activity.popupUi.actionLink("选择图片与 PDF 配置", "只使用所选配置；删除它后会关闭图片与 PDF，不会回落到主模型", () -> choose(sheet, state, selected, true, render));
        sheet.content.addView(chooseVision); chooseVision.setVisibility(selected.mode == LocalAgentCredentials.VisionMode.PROFILE ? View.VISIBLE : View.GONE);
        modes.setOnCheckedChangeListener((group, id) -> {
            for (int i = 0; i < buttons.length; i++) if (buttons[i].getId() == id) selected.mode = values[i];
            chooseVision.setVisibility(selected.mode == LocalAgentCredentials.VisionMode.PROFILE ? View.VISIBLE : View.GONE); render.run();
        });
        sheet.content.addView(activity.popupUi.label("选用独立配置会把所选图片、PDF 页面和本次对话上下文发送给该配置的服务。模型是否支持图片需要实际验证；切换角色不会自动测试。"));
        sheet.setPrimary("保存分工", () -> {
            if (!live(sheet)) return;
            try {
                credentials.setRoles(selected.mainId, selected.mode, selected.savedVisionId());
                sheet.dismiss(); changed.run(); if (saved != null) saved.run();
                activity.notice("模型分工已保存，仅影响后续发送");
            } catch (IllegalArgumentException invalid) { sheet.setError(invalid.getMessage()); }
            catch (Exception error) { sheet.setError("模型分工尚未确认保存，请重试。原配置不会自动换成其他账户。"); }
        });
        sheet.setSecondary("取消", sheet::dismiss); render.run(); sheet.show();
    }

    private void choose(DialogUi.Sheet parent, LocalAgentCredentials.Snapshot state, Selection selected, boolean vision, Runnable render) {
        if (!live(parent)) return;
        String title = vision ? "选择图片与 PDF 配置" : "选择主模型";
        DialogUi.Sheet picker = sheets.create("模型分工", title, "选择只更改当前表单，仍需返回后点“保存分工”。这里不显示或复制 API Key。");
        if (!vision) picker.content.addView(activity.popupUi.actionLink("暂不设置主模型", "普通自由对话暂停；已指定的独立图片配置可保持", () -> {
            if (!live(picker) || !parent.dialog.isShowing()) return;
            selected.mainId = ""; picker.dismiss(); render.run();
        }));
        if (state.profiles.isEmpty()) picker.content.addView(activity.popupUi.label("还没有已保存的配置。请先在模型设置中添加并保存配置，再选择分工。"));
        for (LocalAgentCredentials.Profile profile : state.profiles) {
            String sub = (profile.config.isRelay() ? "AI Anywhere 中继 · " : "") + profile.config.model
                    + "\n" + java.net.URI.create(profile.config.endpoint).getAuthority();
            View row = activity.popupUi.actionLink(profile.name, sub, () -> {
                if (!live(picker) || !parent.dialog.isShowing()) return;
                if (vision) selected.visionId = profile.id; else selected.mainId = profile.id;
                picker.dismiss(); render.run();
            });
            row.setContentDescription((vision ? "图片与 PDF 配置：" : "主模型配置：") + profile.name); picker.content.addView(row);
        }
        picker.setSecondary("取消", picker::dismiss); picker.show();
    }

    private boolean live(DialogUi.Sheet sheet) {
        return sheet.dialog.isShowing() && activity.foreground && !activity.isFinishing() && !activity.isDestroyed();
    }

    static final class Selection {
        String mainId, visionId;
        LocalAgentCredentials.VisionMode mode;
        Selection(LocalAgentCredentials.Snapshot state) { mainId = state.activeId; mode = state.visionMode; visionId = state.visionProfileId; }
        String savedVisionId() { return mode == LocalAgentCredentials.VisionMode.PROFILE ? visionId : ""; }
    }
    static String mainLabel(LocalAgentCredentials.Snapshot state, String id) {
        LocalAgentCredentials.Profile profile = state.find(id);
        return profile == null ? "主模型：未设置\n普通文字对话需要先选择主模型；本机查询仍可使用。"
                : "主模型：" + profile.name + "\n" + profile.config.model;
    }
    static String visionLabel(LocalAgentCredentials.Snapshot state, LocalAgentCredentials.VisionMode mode, String id, String mainId) {
        if (mode == LocalAgentCredentials.VisionMode.OFF) return "图片与 PDF：已关闭\n新的图文请求会保留草稿，不会改用主模型。删除专用配置也会进入关闭状态；已发任务不变。";
        LocalAgentCredentials.Profile main = state.find(mainId);
        if (main != null && main.config.isComputerModel()) return "图片与扫描 PDF：电脑上的 " + main.name + "\n" + main.config.model;
        if (mode == LocalAgentCredentials.VisionMode.FOLLOW_MAIN) {
            return main == null ? "图片与 PDF：使用主模型，但尚未设置主模型。发送前需先配置。"
                    : "图片与 PDF：使用主模型 · " + main.name + "\n" + main.config.model;
        }
        LocalAgentCredentials.Profile chosen = state.find(id);
        return chosen == null ? "图片与 PDF：尚未选择独立配置。请先选择已保存的配置，再保存分工。"
                : "图片与 PDF：独立配置 · " + chosen.name + "\n" + chosen.config.model + "\n即使未设置主模型，也使用这项配置处理图片与 PDF。";
    }
}
