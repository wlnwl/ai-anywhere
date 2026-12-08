package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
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
    /** Search and pending selection live only while this user-operated screen is open. */
    private static final class BrowseState {
        String query = "";
        LocalAgentMemory.Kind kind;
        boolean onlySelected;
        final LinkedHashSet<String> pending = new LinkedHashSet<>();
        BrowseState() {}
        BrowseState(Set<String> selected) { pending.addAll(selected); }
        void retainExisting(List<LocalAgentMemory.Entry> entries) {
            Set<String> existing = new LinkedHashSet<>();
            for (LocalAgentMemory.Entry entry : entries) existing.add(entry.id);
            pending.retainAll(existing);
        }
    }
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
    private void manager(Runnable back) { manager(back, new BrowseState()); }
    private void manager(Runnable back, BrowseState state) {
        DialogUi.Sheet sheet = sheet("记忆与个人资料", "只保存你亲手添加的内容，使用独立 Android Keystore 密钥加密。不会从聊天自动提取，也不会读取其他应用资料。");
        try {
            browser(sheet, state, false, entry -> { sheet.dismiss(); editor(entry, () -> manager(back, state)); });
            sheet.setPrimary("添加记忆或资料", () -> { sheet.dismiss(); editor(null, () -> manager(back, state)); });
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.content.addView(ui.actionLink("忘记全部记忆与资料", "只清除此记忆库和独立密钥，不影响模型配置、技能或聊天记录", () -> {
            DialogUi.Sheet confirm = sheet("忘记全部记忆与资料？", "本机记忆库及其密钥将删除，后续消息不再附上这些内容。已发送给模型的内容无法撤回；旧聊天中的相关回复不会自动清除。");
            confirm.setPrimary("忘记全部", () -> {
                try { memory.forgetAll(); confirm.dismiss(); sheet.dismiss(); manager(back, state); }
                catch (IOException error) { confirm.setError(error.getMessage()); }
            });
            confirm.setSecondary("取消", confirm::dismiss); confirm.show();
        }));
        sheet.setSecondary(back == null ? "关闭" : "返回选择", () -> { sheet.dismiss(); if (back != null) back.run(); });
        sheet.show();
    }
    private void picker(Set<String> selected, Consumer<Set<String>> onPicked) {
        picker(new BrowseState(selected), onPicked);
    }
    private void picker(BrowseState state, Consumer<Set<String>> onPicked) {
        DialogUi.Sheet sheet = sheet("选用记忆与个人资料", "只应用到当前手机 Agent 对话。下次主动发送消息时，所选内容会解密后发给当前配置的模型服务；不会自动加入其他对话。");
        try {
            Runnable render = browser(sheet, state, true, null);
            sheet.content.addView(ui.actionLink("管理记忆与资料", "添加、编辑或忘记", () -> {
                sheet.dismiss(); manager(() -> picker(state, onPicked));
            }));
            sheet.content.addView(ui.actionLink("清空本次选择", "本对话不再附带；内容仍加密保存在本机", () -> {
                state.pending.clear(); sheet.setError(null); render.run();
            }));
            sheet.setPrimary("用于当前对话", () -> {
                try {
                    state.retainExisting(memory.list()); render.run();
                    memory.context(state.pending);
                    Set<String> result = Collections.unmodifiableSet(new LinkedHashSet<>(state.pending));
                    sheet.dismiss(); if (onPicked != null) onPicked.accept(result);
                } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
            });
        } catch (IOException error) { sheet.setError(error.getMessage()); }
        sheet.setSecondary("取消", sheet::dismiss); sheet.show();
    }
    private Runnable browser(DialogUi.Sheet sheet, BrowseState state, boolean selecting, Consumer<LocalAgentMemory.Entry> edit) throws IOException {
        // Read/decrypt once per open or return from an edit. Typing filters this bounded in-memory snapshot.
        List<LocalAgentMemory.Entry> entries = memory.list();
        state.retainExisting(entries);
        EditText search = ui.field("搜索标题、正文或标签", state.query, false);
        search.setContentDescription("搜索标题、正文或标签");
        search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        sheet.content.addView(search);
        Button clear = ChatSurfaceUi.pillButton(activity, AppPalette.read(activity), "清空搜索", false, false, () -> search.setText(""));
        clear.setContentDescription("清空搜索"); sheet.content.addView(clear);
        RadioGroup kinds = new RadioGroup(activity); kinds.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton all = kindButton("全部"), fact = kindButton("记忆"), profile = kindButton("个人资料");
        kinds.addView(all); kinds.addView(fact); kinds.addView(profile);
        kinds.check(state.kind == null ? all.getId() : state.kind == LocalAgentMemory.Kind.MEMORY ? fact.getId() : profile.getId());
        HorizontalScrollView filters = new HorizontalScrollView(activity); filters.setHorizontalScrollBarEnabled(false); filters.addView(kinds);
        sheet.content.addView(filters, new LinearLayout.LayoutParams(-1, -2));
        CheckBox selectedOnly = new CheckBox(activity);
        selectedOnly.setText("只看已选"); selectedOnly.setContentDescription("只看已选"); style(selectedOnly);
        selectedOnly.setChecked(state.onlySelected);
        if (selecting) sheet.content.addView(selectedOnly);
        TextView count = ui.label(""); count.setContentDescription("记忆搜索结果与选择数量"); sheet.content.addView(count);
        LinearLayout results = new LinearLayout(activity); results.setOrientation(LinearLayout.VERTICAL);
        sheet.content.addView(results, new LinearLayout.LayoutParams(-1, -2));
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            List<LocalAgentMemory.Entry> shown = LocalAgentMemory.filter(entries, state.query, state.kind, state.pending, selecting && state.onlySelected);
            clear.setEnabled(!state.query.isEmpty());
            count.setText((selecting ? "已选 " + state.pending.size() + " 条 · " : "") + "显示 " + shown.size() + " / " + entries.size() + " 条"
                    + (selecting ? " · 最多选 " + LocalAgentMemory.MAX_SELECTION + " 条" : " · 最近更新在前"));
            results.removeAllViews();
            if (shown.isEmpty()) results.addView(ui.label(entries.isEmpty() ? "还没有保存内容。请先添加记忆或资料。"
                    : selecting && state.onlySelected && state.pending.isEmpty() ? "当前没有已选内容。取消“只看已选”后可以选择。"
                    : selecting && state.onlySelected ? "没有匹配内容。可清空搜索、切换为全部或取消只看已选。" : "没有匹配内容。可清空搜索或切换为全部。"));
            for (LocalAgentMemory.Entry entry : shown) {
                if (!selecting) {
                    results.addView(ui.actionLink(entry.kind.label + " · " + entry.title, metadata(entry), () -> edit.accept(entry)));
                    continue;
                }
                CheckBox check = new CheckBox(activity); check.setText(entry.kind.label + " · " + entry.title);
                check.setContentDescription("选用记忆：" + entry.title); check.setTextSize(15); style(check);
                check.setChecked(state.pending.contains(entry.id));
                check.setOnCheckedChangeListener((button, checked) -> {
                    if (checked && state.pending.size() >= LocalAgentMemory.MAX_SELECTION) {
                        button.setChecked(false); sheet.setError("每个对话最多选用 " + LocalAgentMemory.MAX_SELECTION + " 条记忆或资料。"); return;
                    }
                    if (checked) state.pending.add(entry.id); else state.pending.remove(entry.id);
                    sheet.setError(null); render[0].run();
                });
                results.addView(check, new LinearLayout.LayoutParams(-1, -2));
                View preview = ui.actionLink("查看这条内容", metadata(entry), () -> preview(entry));
                preview.setContentDescription("查看记忆：" + entry.title); results.addView(preview);
            }
        };
        kinds.setOnCheckedChangeListener((group, id) -> { state.kind = id == all.getId() ? null : id == fact.getId() ? LocalAgentMemory.Kind.MEMORY : LocalAgentMemory.Kind.PROFILE; render[0].run(); });
        selectedOnly.setOnCheckedChangeListener((button, checked) -> { state.onlySelected = checked; render[0].run(); });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) { state.query = text.toString(); render[0].run(); }
            public void afterTextChanged(Editable text) {}
        });
        render[0].run(); return render[0];
    }
    private RadioButton kindButton(String label) {
        RadioButton result = new RadioButton(activity); result.setId(View.generateViewId()); result.setText(label);
        result.setContentDescription("筛选" + label); result.setTextColor(ui.label("").getCurrentTextColor()); result.setButtonTintList(ColorStateList.valueOf(ui.accentColor())); return result;
    }
    private void style(CheckBox check) { check.setTextColor(ui.label("").getCurrentTextColor()); check.setButtonTintList(ColorStateList.valueOf(ui.accentColor())); }
    private static String metadata(LocalAgentMemory.Entry entry) {
        return "本机加密 · " + entry.content.length() + " 字符" + (entry.keywords.isEmpty() ? "" : " · 标签：" + String.join("、", entry.keywords));
    }
    private void preview(LocalAgentMemory.Entry entry) {
        DialogUi.Sheet sheet = sheet(entry.kind.label + " · " + entry.title, "用户手动保存 · 本机加密存储");
        TextView content = ui.label(entry.content); content.setTextSize(14); content.setTextIsSelectable(true);
        if (!entry.keywords.isEmpty()) sheet.content.addView(ui.label("检索标签：" + String.join("、", entry.keywords)));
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
        EditText keywords = ui.field("检索标签（可选，空格或逗号分隔）", entry == null ? "" : String.join(" ", entry.keywords), false);
        content.setMinLines(6); content.setMaxLines(14);
        sheet.content.addView(ui.label("标题")); sheet.content.addView(title);
        sheet.content.addView(ui.label("内容")); sheet.content.addView(content);
        sheet.content.addView(ui.label("仅用于本机查找 · 最多 " + LocalAgentMemory.MAX_KEYWORDS + " 个标签，每个 " + LocalAgentMemory.MAX_KEYWORD + " 字符")); sheet.content.addView(keywords);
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
                        title.getText().toString(), content.getText().toString(), LocalAgentMemory.parseKeywords(keywords.getText().toString()));
                sheet.dismiss(); back.run();
            } catch (IOException | IllegalArgumentException error) { sheet.setError(error.getMessage()); }
        });
        sheet.setSecondary("取消", () -> { sheet.dismiss(); back.run(); }); sheet.show();
    }
}
