package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Native management and explicit current-chat selection. Opening or saving never sends a message. */
final class LocalAgentSkillsUi {
    private final MainActivity activity;
    private final DialogUi ui;
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();

    LocalAgentSkillsUi(MainActivity activity) {
        this.activity = activity;
        ui = activity.popupUi;
    }

    void openManager() { close(); manager(null); }

    void openPicker(Set<String> selected, Consumer<Set<String>> onPicked) {
        close();
        picker(selected == null ? Collections.emptySet() : selected, onPicked);
    }

    String context(Set<String> ids) throws IOException { return library().context(ids); }

    private LocalAgentSkills library() throws IOException {
        return new LocalAgentSkills(activity.getFilesDir(), LocalAgentSkills.loadBundled(activity.getAssets()::open));
    }

    void close() {
        for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss();
        sheets.clear();
    }

    private DialogUi.Sheet sheet(String title, String detail) {
        DialogUi.Sheet value = ui.create("本机 Agent", title, detail);
        sheets.add(value);
        value.dialog.setOnDismissListener(dialog -> sheets.remove(value));
        return value;
    }

    private void manager(Runnable back) {
        DialogUi.Sheet sheet = sheet("技能与知识", "保存在这部手机的应用私有目录。只有你在对话里选用并发送消息时，内容才会发给当前模型；保存不会开启任何工具权限。");
        try {
            List<LocalAgentSkills.Entry> entries = library().list();
            sheet.content.addView(ui.label("我的内容"));
            if (entries.stream().noneMatch(entry -> !entry.builtin)) sheet.content.addView(ui.label("还没有自建内容。下方内置资料也需要主动选用。"));
            boolean builtinHeading = false;
            for (LocalAgentSkills.Entry entry : entries) {
                if (entry.builtin && !builtinHeading) { sheet.content.addView(ui.label("内置参考资料 · Mika · 只读")); builtinHeading = true; }
                sheet.content.addView(ui.actionLink(entry.kind.label + " · " + entry.title,
                        entry.summary.isEmpty() ? entry.body.length() + " 字符" : entry.summary, () -> {
                    if (entry.builtin) { preview(entry); return; }
                    sheet.dismiss();
                    editor(entry, () -> manager(back));
                }));
            }
            sheet.content.addView(ui.actionLink("内置资料来源与许可", "Mika · Copyright 2026 wangzan101 · Apache-2.0", this::license));
            sheet.setPrimary("新建技能或知识", () -> {
                sheet.dismiss();
                editor(null, () -> manager(back));
            });
        } catch (IOException error) {
            sheet.setError(error.getMessage());
            sheet.setPrimaryEnabled(false);
        }
        sheet.setSecondary(back == null ? "关闭" : "返回选择", () -> {
            sheet.dismiss();
            if (back != null) back.run();
        });
        sheet.show();
    }

    private void picker(Set<String> selected, Consumer<Set<String>> onPicked) {
        DialogUi.Sheet sheet = sheet("选用技能与知识", "只应用到当前手机 Agent 对话。点击下方确定后，下次发送才会附上所选内容；不会自动执行其中的命令。");
        LinkedHashSet<String> pending = new LinkedHashSet<>();
        try {
            List<LocalAgentSkills.Entry> entries = library().list();
            for (LocalAgentSkills.Entry entry : entries) if (selected.contains(entry.id)) pending.add(entry.id);
            TextView count = ui.label("已选 " + pending.size() + " 份 · 最多 " + LocalAgentSkills.MAX_SELECTION + " 份");
            sheet.content.addView(count);
            if (entries.isEmpty()) sheet.content.addView(ui.label("先新建一份技能或知识，再回到这里选择。"));
            for (LocalAgentSkills.Entry entry : entries) {
                CheckBox check = new CheckBox(activity);
                check.setText((entry.builtin ? "内置 · " : "我的 · ") + entry.kind.label + " · " + entry.title);
                check.setTextColor(count.getCurrentTextColor());
                check.setTextSize(15);
                check.setButtonTintList(ColorStateList.valueOf(ui.accentColor()));
                check.setChecked(pending.contains(entry.id));
                check.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) pending.add(entry.id); else pending.remove(entry.id);
                    count.setText("已选 " + pending.size() + " 份 · 最多 " + LocalAgentSkills.MAX_SELECTION + " 份");
                    sheet.setError(null);
                });
                sheet.content.addView(check, new LinearLayout.LayoutParams(-1, -2));
                sheet.content.addView(ui.actionLink("查看内容", entry.summary.isEmpty() ? entry.body.length() + " 字符" : entry.summary,
                        () -> preview(entry)));
            }
            sheet.content.addView(ui.actionLink("管理技能与知识", "新建、编辑或删除本机内容", () -> {
                sheet.dismiss();
                manager(() -> picker(pending, onPicked));
            }));
            sheet.content.addView(ui.actionLink("清空本次选择", "保留已保存的内容，本对话不再使用", () -> {
                sheet.dismiss();
                picker(Collections.emptySet(), onPicked);
            }));
            sheet.setPrimary("用于当前对话", () -> {
                try {
                    library().context(pending); // Validate the same size boundary used at send time.
                    Set<String> result = Collections.unmodifiableSet(new LinkedHashSet<>(pending));
                    sheet.dismiss();
                    if (onPicked != null) onPicked.accept(result);
                } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
            });
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.show();
    }

    private void preview(LocalAgentSkills.Entry entry) {
        DialogUi.Sheet sheet = sheet(entry.kind.label + " · " + entry.title, entry.summary + "\n\n" + entry.source);
        TextView content = ui.label(entry.body);
        content.setTextIsSelectable(true);
        content.setTextSize(14);
        sheet.content.addView(content);
        sheet.setSecondary("返回", sheet::dismiss);
        sheet.show();
    }

    private void license() {
        DialogUi.Sheet sheet = sheet("内置资料来源与许可", "所选文字资料来自 Mika；部分内容有适配修改，具体来源和修改说明可在每条资料中查看。");
        try {
            TextView text = ui.label(LocalAgentSkills.bundledLicense(activity.getAssets()::open));
            text.setTextIsSelectable(true);
            sheet.content.addView(text);
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.setSecondary("返回", sheet::dismiss);
        sheet.show();
    }

    private void editor(LocalAgentSkills.Entry entry, Runnable back) {
        DialogUi.Sheet sheet = sheet(entry == null ? "新建技能或知识" : "编辑技能或知识",
                "技能记录做事方法；知识记录参考事实。正文最多 " + LocalAgentSkills.MAX_BODY + " 字符，支持 Markdown。保存后仍需在对话中主动选用。");
        RadioGroup kinds = new RadioGroup(activity);
        kinds.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton skill = new RadioButton(activity), knowledge = new RadioButton(activity);
        skill.setId(android.view.View.generateViewId());
        knowledge.setId(android.view.View.generateViewId());
        skill.setText("技能 · 做事方法"); knowledge.setText("知识 · 参考事实");
        int textColor = ui.label("").getCurrentTextColor();
        for (RadioButton choice : new RadioButton[]{skill, knowledge}) {
            choice.setTextColor(textColor);
            choice.setButtonTintList(ColorStateList.valueOf(ui.accentColor()));
            kinds.addView(choice);
        }
        kinds.check(entry != null && entry.kind == LocalAgentSkills.Kind.KNOWLEDGE ? knowledge.getId() : skill.getId());
        sheet.content.addView(kinds);
        EditText title = ui.field("标题", entry == null ? "" : entry.title, false);
        EditText summary = ui.field("简介（可选）", entry == null ? "" : entry.summary, true);
        EditText body = ui.field("写下你的方法或参考知识", entry == null ? "" : entry.body, true);
        body.setMinLines(8); body.setMaxLines(16);
        sheet.content.addView(ui.label("标题")); sheet.content.addView(title);
        sheet.content.addView(ui.label("简介")); sheet.content.addView(summary);
        sheet.content.addView(ui.label("正文")); sheet.content.addView(body);
        if (entry != null) sheet.content.addView(ui.actionLink("删除这份内容", "从本机技能库移除，后续消息不再附上它", () -> {
            DialogUi.Sheet confirm = sheet("删除“" + entry.title + "”？", "删除不会撤回已经发送给模型的内容。");
            confirm.setPrimary("删除", () -> {
                try {
                    library().delete(entry.id);
                    confirm.dismiss(); sheet.dismiss(); back.run();
                } catch (IOException | IllegalArgumentException error) { confirm.setError(error.getMessage()); }
            });
            confirm.setSecondary("取消", confirm::dismiss);
            confirm.show();
        }));
        sheet.setPrimary("保存", () -> {
            try {
                library().save(entry == null ? null : entry.id, kinds.getCheckedRadioButtonId() == knowledge.getId()
                        ? LocalAgentSkills.Kind.KNOWLEDGE : LocalAgentSkills.Kind.SKILL,
                        title.getText().toString(), summary.getText().toString(), body.getText().toString());
                sheet.dismiss(); back.run();
            } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
        });
        sheet.setSecondary("取消", () -> { sheet.dismiss(); back.run(); });
        sheet.show();
    }
}
