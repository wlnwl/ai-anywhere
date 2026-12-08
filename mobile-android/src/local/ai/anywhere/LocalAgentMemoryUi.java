package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.view.View;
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

/** User-operated private memory management. Never observes or extracts chat messages. */
final class LocalAgentMemoryUi {
    private final MainActivity activity;
    private final DialogUi ui;
    private final LocalAgentMemory memory;
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();
    LocalAgentMemoryUi(MainActivity activity) {
        this.activity = activity; ui = activity.popupUi;
        memory = new LocalAgentMemory(activity.getFilesDir(), new LocalAgentMemoryCipher());
    }
    void openManager() { close(); manager(null); }
    void openPicker(Set<String> selected, Consumer<Set<String>> onPicked) {
        close(); picker(selected == null ? Collections.emptySet() : selected, onPicked);
    }
    /** Ephemeral plaintext for this user-initiated request; the caller must not persist this context in chat JSON. */
    String context(Set<String> ids) throws IOException { return memory.context(ids); }
    void close() { for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss(); sheets.clear(); }
    private DialogUi.Sheet sheet(String title, String detail) {
        DialogUi.Sheet result = ui.create("本机 Agent", title, detail);
        sheets.add(result); result.dialog.setOnDismissListener(dialog -> sheets.remove(result)); return result;
    }
    private void manager(Runnable back) {
        DialogUi.Sheet sheet = sheet("记忆与个人资料", "只保存你亲手添加的内容，使用独立 Android Keystore 密钥加密。不会从聊天自动提取，也不会读取其他应用资料。");
        try {
            List<LocalAgentMemory.Entry> entries = memory.list();
            if (entries.isEmpty()) sheet.content.addView(ui.label("还没有保存内容。你可以添加偏好、长期事项或自己愿意提供的个人资料。"));
            for (LocalAgentMemory.Entry entry : entries) sheet.content.addView(ui.actionLink(entry.kind.label + " · " + entry.title,
                    "加密保存在本机 · " + entry.content.length() + " 字符", () -> { sheet.dismiss(); editor(entry, () -> manager(back)); }));
            sheet.setPrimary("添加记忆或资料", () -> { sheet.dismiss(); editor(null, () -> manager(back)); });
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.content.addView(ui.actionLink("忘记全部记忆与资料", "只清除此记忆库和独立密钥，不影响模型配置、技能或聊天记录", () -> {
            DialogUi.Sheet confirm = sheet("忘记全部记忆与资料？", "本机记忆库及其密钥将删除，后续消息不再附上这些内容。已发送给模型的内容无法撤回；旧聊天中的相关回复不会自动清除。");
            confirm.setPrimary("忘记全部", () -> {
                try { memory.forgetAll(); confirm.dismiss(); sheet.dismiss(); manager(back); }
                catch (IOException error) { confirm.setError(error.getMessage()); }
            });
            confirm.setSecondary("取消", confirm::dismiss); confirm.show();
        }));
        sheet.setSecondary(back == null ? "关闭" : "返回选择", () -> { sheet.dismiss(); if (back != null) back.run(); });
        sheet.show();
    }
    private void picker(Set<String> selected, Consumer<Set<String>> onPicked) {
        DialogUi.Sheet sheet = sheet("选用记忆与个人资料", "只应用到当前手机 Agent 对话。下次主动发送消息时，所选内容会解密后发给当前配置的模型服务；不会自动加入其他对话。");
        LinkedHashSet<String> pending = new LinkedHashSet<>();
        try {
            List<LocalAgentMemory.Entry> entries = memory.list();
            for (LocalAgentMemory.Entry entry : entries) if (selected.contains(entry.id)) pending.add(entry.id);
            TextView count = ui.label("已选 " + pending.size() + " 条 · 最多 " + LocalAgentMemory.MAX_SELECTION + " 条");
            sheet.content.addView(count);
            if (entries.isEmpty()) sheet.content.addView(ui.label("先添加一条记忆或资料，然后回到这里主动选择。"));
            for (LocalAgentMemory.Entry entry : entries) {
                CheckBox check = new CheckBox(activity);
                check.setText(entry.kind.label + " · " + entry.title); check.setTextSize(15);
                check.setTextColor(count.getCurrentTextColor()); check.setButtonTintList(ColorStateList.valueOf(ui.accentColor()));
                check.setChecked(pending.contains(entry.id));
                check.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) pending.add(entry.id); else pending.remove(entry.id);
                    count.setText("已选 " + pending.size() + " 条 · 最多 " + LocalAgentMemory.MAX_SELECTION + " 条"); sheet.setError(null);
                });
                sheet.content.addView(check, new LinearLayout.LayoutParams(-1, -2));
                sheet.content.addView(ui.actionLink("查看这条内容", "确认后再选用", () -> preview(entry)));
            }
            sheet.content.addView(ui.actionLink("管理记忆与资料", "添加、编辑或忘记", () -> {
                sheet.dismiss(); manager(() -> picker(pending, onPicked));
            }));
            sheet.content.addView(ui.actionLink("清空本次选择", "本对话不再附带；内容仍加密保存在本机", () -> {
                sheet.dismiss(); picker(Collections.emptySet(), onPicked);
            }));
            sheet.setPrimary("用于当前对话", () -> {
                try {
                    memory.context(pending);
                    Set<String> result = Collections.unmodifiableSet(new LinkedHashSet<>(pending));
                    sheet.dismiss(); if (onPicked != null) onPicked.accept(result);
                } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
            });
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.setSecondary("取消", sheet::dismiss); sheet.show();
    }
    private void preview(LocalAgentMemory.Entry entry) {
        DialogUi.Sheet sheet = sheet(entry.kind.label + " · " + entry.title, "用户手动保存 · 本机加密存储");
        TextView content = ui.label(entry.content); content.setTextSize(14); content.setTextIsSelectable(true);
        sheet.content.addView(content); sheet.setSecondary("返回", sheet::dismiss); sheet.show();
    }
    private void editor(LocalAgentMemory.Entry entry, Runnable back) {
        DialogUi.Sheet sheet = sheet(entry == null ? "添加记忆或资料" : "编辑记忆或资料",
                "你可以记录长期偏好、事项或自己愿意提供的个人资料。内容最多 " + LocalAgentMemory.MAX_CONTENT + " 字符；保存不等于授权发送，还需在对话中选用。");
        RadioGroup kinds = new RadioGroup(activity); kinds.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton fact = new RadioButton(activity), profile = new RadioButton(activity);
        fact.setId(View.generateViewId()); profile.setId(View.generateViewId());
        fact.setText("长期记忆"); profile.setText("个人资料");
        for (RadioButton kind : new RadioButton[]{fact, profile}) {
            kind.setTextColor(ui.label("").getCurrentTextColor()); kind.setButtonTintList(ColorStateList.valueOf(ui.accentColor())); kinds.addView(kind);
        }
        kinds.check(entry != null && entry.kind == LocalAgentMemory.Kind.PROFILE ? profile.getId() : fact.getId());
        sheet.content.addView(kinds);
        EditText title = ui.field("标题", entry == null ? "" : entry.title, false);
        EditText content = ui.field("只填写你愿意保存的内容", entry == null ? "" : entry.content, true);
        content.setMinLines(6); content.setMaxLines(14);
        sheet.content.addView(ui.label("标题")); sheet.content.addView(title);
        sheet.content.addView(ui.label("内容")); sheet.content.addView(content);
        if (entry != null) sheet.content.addView(ui.actionLink("忘记这条内容", "后续消息不再附带；不自动清除旧聊天回复", () -> {
            DialogUi.Sheet confirm = sheet("忘记“" + entry.title + "”？", "这条内容将从加密记忆库移除。已经发送给模型的内容无法撤回，旧聊天中的相关回复不会自动清除。");
            confirm.setPrimary("忘记", () -> {
                try { memory.forget(entry.id); confirm.dismiss(); sheet.dismiss(); back.run(); }
                catch (IOException | IllegalArgumentException error) { confirm.setError(error.getMessage()); }
            });
            confirm.setSecondary("取消", confirm::dismiss); confirm.show();
        }));
        sheet.setPrimary("保存到本机", () -> {
            try {
                memory.save(entry == null ? null : entry.id, kinds.getCheckedRadioButtonId() == profile.getId()
                        ? LocalAgentMemory.Kind.PROFILE : LocalAgentMemory.Kind.MEMORY,
                        title.getText().toString(), content.getText().toString());
                sheet.dismiss(); back.run();
            } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
        });
        sheet.setSecondary("取消", () -> { sheet.dismiss(); back.run(); }); sheet.show();
    }
}
