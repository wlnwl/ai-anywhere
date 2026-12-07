package local.ai.anywhere;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import java.util.*;

/** The same account-scoped project room used by the web workbench. */
final class ResearchRoomUi {
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final LinkedHashSet<String> targets = new LinkedHashSet<>();
    private final LinkedHashMap<String,JSONObject> catalog = new LinkedHashMap<>();
    private String account = "", origin = "", key = "", requestId = "", action = "";
    private boolean settingUp, dirty, ready, restoring;
    private JSONArray bindings = new JSONArray();
    private int nextBinding, visibleCount;
    private final List<String> bindingErrors = new ArrayList<>();
    private JSONObject directory, project, outbox;
    private Dialog dialog;
    private AlertDialog picker;
    private AppPalette colors;
    private TextView status;
    private LinearLayout transcript, composer;
    private ScrollView scroll;
    private EditText draft, historyFilter;
    private Button setup, recipients, send;
    private CheckBox search;
    private final Runnable reload = () -> {
        if (dialog != null && ready && requestId.isEmpty()) request("collab.list", new JSONObject());
    };

    ResearchRoomUi(MainActivity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("research-room", 0);
    }

    void authenticated(String accountId, String relayOrigin) {
        if (accountId.isEmpty() || relayOrigin.isEmpty()) { disconnected(); return; }
        if (!account.equals(accountId) || !origin.equals(relayOrigin)) {
            destroy();
            account = accountId;
            origin = relayOrigin;
            key = origin + "|" + account + "|";
        }
        ready = true;
        resume();
    }

    void disconnected() {
        ready = false;
        // A handshake may change the account. Close all account-scoped content immediately.
        destroy();
        account = origin = key = "";
    }

    void resume() { if (dialog != null) schedule(); }

    void destroy() {
        if (dialog != null) dialog.dismiss();
        activity.syncHandler.removeCallbacks(reload);
    }

    void open() {
        if (dialog != null) return;
        if (!ready) { activity.notice("请先连接中继并登录团队账号"); return; }
        colors = AppPalette.read(activity);
        visibleCount = 30;
        targets.clear();
        targets.addAll(prefs.getStringSet(key + "targets", Collections.emptySet()));
        String saved = prefs.getString(key + "outbox", "");
        try { outbox = saved.isEmpty() ? null : new JSONObject(saved); }
        catch (JSONException ignored) { outbox = null; }
        dialog = new Dialog(activity, colors.day ? android.R.style.Theme_Material_Light_NoActionBar : android.R.style.Theme_Material_NoActionBar);
        LinearLayout page = column();
        page.setBackgroundColor(colors.canvasStart);
        page.setPadding(dp(12), dp(4), dp(12), dp(8));
        LinearLayout bar = row();
        bar.addView(button("返回", () -> dialog.dismiss()));
        TextView title = label("资料聊天室", 19, true);
        bar.addView(title, weight());
        bar.addView(button("查记录", () -> {
            boolean open = historyFilter.getVisibility() == View.GONE;
            historyFilter.setVisibility(open ? View.VISIBLE : View.GONE);
            if (open) historyFilter.requestFocus(); else historyFilter.setText("");
        }));
        bar.addView(button("刷新", () -> { dirty = true; schedule(); }));
        page.addView(bar);
        historyFilter = new EditText(activity);
        historyFilter.setSingleLine(); historyFilter.setHint("查找问题、回复或来源链接");
        historyFilter.setTextColor(colors.text); historyFilter.setHintTextColor(colors.hint);
        historyFilter.setVisibility(View.GONE); page.addView(historyFilter);
        historyFilter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (dialog != null && project != null) render();
            }
            public void afterTextChanged(Editable value) {}
        });
        status = label("正在读取项目…", 13, false);
        status.setTextColor(colors.muted);
        page.addView(status);
        setup = button("创建资料项目", () -> {
            if (!requestId.isEmpty()) return;
            settingUp = true;
            bindingErrors.clear();
            request("collab.list", new JSONObject());
        });
        page.addView(setup);
        setup.setVisibility(View.GONE);
        scroll = new ScrollView(activity);
        transcript = column();
        scroll.addView(transcript);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        composer = column();
        draft = new EditText(activity);
        draft.setHint("在项目里提问或分享资料…");
        draft.setTextColor(colors.text);
        draft.setHintTextColor(colors.hint);
        draft.setMinLines(1); draft.setMaxLines(4);
        draft.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        draft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
        draft.setText(outbox == null ? prefs.getString(key + "draft", "") : outbox.optString("text"));
        draft.setSelection(draft.length());
        composer.addView(draft);
        LinearLayout actions = row();
        recipients = button("@ 渠道", this::pickTargets);
        actions.addView(recipients);
        search = new CheckBox(activity);
        search.setText("联网搜索"); search.setTextColor(colors.text);
        search.setChecked(prefs.getBoolean(key + "search", false));
        search.setOnClickListener(v -> prefs.edit().putBoolean(key + "search", search.isChecked()).apply());
        actions.addView(search, weight());
        send = button("发送", this::submit);
        actions.addView(send);
        composer.addView(actions);
        composer.setVisibility(View.GONE);
        page.addView(composer);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        draft.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!restoring && dialog != null && !key.isEmpty()) prefs.edit().putString(key + "draft", s.toString()).apply();
                updateControls();
            }
            public void afterTextChanged(Editable value) {}
        });
        dialog.setContentView(page);
        dialog.setOnDismissListener(x -> {
            if (picker != null) { picker.dismiss(); picker = null; }
            dialog = null;
            activity.syncHandler.removeCallbacks(reload);
            requestId = action = "";
            directory = project = null;
            dirty = settingUp = false;
            catalog.clear();
            bindingErrors.clear();
        });
        Window window = dialog.getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setStatusBarColor(colors.canvasStart);
        window.setNavigationBarColor(colors.canvasStart);
        dialog.show();
        window.setLayout(-1, -1);
        request("collab.list", new JSONObject());
    }

    private void request(String op, JSONObject payload) {
        action = op;
        if (op.equals("collab.list")) dirty = false;
        requestId = UUID.randomUUID().toString();
        activity.js("researchRequest(" + JSONObject.quote(op) + "," + payload + "," + JSONObject.quote(requestId)
            + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
        updateControls();
    }

    private void schedule() {
        if (dialog == null || !ready) return;
        dirty = true;
        activity.syncHandler.removeCallbacks(reload);
        activity.syncHandler.postDelayed(reload, 250);
    }

    void event(JSONObject e) {
        if (dialog == null || !account.equals(e.optString("teamAccountId")) || !origin.equals(e.optString("relayOrigin"))) return;
        if ("researchChanged".equals(e.optString("type"))) { schedule(); return; }
        if (requestId.isEmpty() || !requestId.equals(e.optString("requestId"))) return;
        String op = action;
        requestId = action = "";
        if (!e.optBoolean("ok")) {
            String error = e.optString("error", "请求失败");
            if (op.equals("collab.configureMember") && settingUp) {
                JSONObject member = bindings.optJSONObject(nextBinding - 1);
                bindingErrors.add(channelName(member.optString("deviceId")) + "（" + error + "）");
                configureNext();
                return;
            }
            settingUp = false;
            if (op.equals("collab.room.send") && "room_delivery_unknown".equals(error)) {
                status.setText("发送结果待确认，正在核对原消息。");
                schedule();
            } else {
                if (op.equals("collab.room.send") && !"relay_disconnected".equals(error)) forgetOutbox(false);
                status.setText("请求失败 · " + error + "。可点刷新重试。");
            }
            updateControls();
            return;
        }
        JSONObject data = e.optJSONObject("data");
        if (data == null) data = new JSONObject();
        if (op.equals("collab.list")) {
            directory = data;
            project = ResearchProjectProvisioner.find(directory, prefs.getString(key + "project", ""));
            if (project != null) prefs.edit().putString(key + "project", project.optString("id")).apply();
            catalog.clear();
            for (JSONObject item : rows(directory, "agentCatalog")) catalog.put(item.optString("id"), item);
            if (settingUp && directory.optBoolean("canManageChannels")) {
                if (project == null) {
                    request("collab.createProject", ResearchProjectProvisioner.createPayload());
                } else {
                    bindings = ResearchProjectProvisioner.missingMembers(directory, project);
                    nextBinding = 0;
                    configureNext();
                }
                return;
            }
            settingUp = false;
            render();
        } else if (op.equals("collab.createProject")) {
            JSONObject created = data.optJSONObject("project");
            if (created != null) prefs.edit().putString(key + "project", created.optString("id")).apply();
            request("collab.list", new JSONObject());
        } else if (op.equals("collab.configureMember")) {
            configureNext();
        } else if (op.equals("collab.room.send")) {
            forgetOutbox(true);
            request("collab.list", new JSONObject());
        }
        if (dirty && requestId.isEmpty()) schedule();
    }

    private void configureNext() {
        if (nextBinding < bindings.length()) {
            status.setText("正在加入渠道 " + (nextBinding + 1) + " / " + bindings.length());
            request("collab.configureMember", bindings.optJSONObject(nextBinding++));
            return;
        }
        settingUp = false;
        request("collab.list", new JSONObject());
    }

    private void forgetOutbox(boolean clearDraft) {
        outbox = null;
        SharedPreferences.Editor edit = prefs.edit().remove(key + "outbox");
        if (clearDraft) {
            restoring = true; draft.setText(""); restoring = false;
            edit.remove(key + "draft");
        }
        edit.apply();
    }

    private List<String> members() {
        List<String> ids = new ArrayList<>();
        if (project != null) for (JSONObject member : rows(project, "members")) {
            String id = member.optString("deviceId");
            if (member.optBoolean("enabled") && catalog.containsKey(id)) ids.add(id);
        }
        return ids;
    }

    private String channelName(String id) {
        JSONObject item = catalog.get(id);
        return item == null ? id : item.optString("roomName", item.optString("name", id));
    }

    private void render() {
        List<String> ids = members();
        targets.retainAll(ids);
        boolean owner = directory.optBoolean("canManageChannels");
        boolean missing = project == null || ResearchProjectProvisioner.missingMembers(directory, project).length() > 0;
        setup.setVisibility(owner && missing ? View.VISIBLE : View.GONE);
        setup.setText(project == null ? "创建资料项目并加入渠道" : "补齐项目渠道");
        composer.setVisibility(project == null ? View.GONE : View.VISIBLE);
        if (project == null) {
            transcript.removeAllViews();
            status.setText(owner ? "创建后，团队成员可在这里共同查资料。" : "团队尚未建立资料项目，请团队所有者创建。");
            return;
        }
        String info = ids.size() + " / " + catalog.size() + " 个渠道已加入";
        List<String> blocked = new ArrayList<>();
        JSONArray unbound = ResearchProjectProvisioner.unboundMembers(directory, project);
        for (int i = 0; i < unbound.length(); i++) {
            JSONObject agent = unbound.optJSONObject(i);
            if (agent != null) blocked.add(channelName(agent.optString("id")));
        }
        if (!blocked.isEmpty()) info += " · 待绑定工作目录：" + android.text.TextUtils.join("、", blocked);
        if (!bindingErrors.isEmpty()) info += " · 加入失败：" + android.text.TextUtils.join("、", bindingErrors);
        List<JSONObject> messages = rows(project, "roomMessages");
        messages.removeIf(message -> !message.optString("workspaceId").isEmpty());
        if (outbox != null) {
            for (JSONObject item : messages) if (outbox.optString("messageId").equals(item.optString("id"))) { forgetOutbox(true); break; }
            if (outbox != null) info += " · 上次发送尚未确认，可用原消息重试";
        }
        status.setText(info);
        int oldY = scroll.getScrollY();
        boolean atBottom = transcript.getChildCount() == 0 || !scroll.canScrollVertically(1);
        transcript.removeAllViews();
        Map<String,List<JSONObject>> replies = new HashMap<>();
        for (JSONObject task : rows(project, "tasks")) {
            String id = task.optString("roomMessageId");
            if (!id.isEmpty()) {
                if (!replies.containsKey(id)) replies.put(id, new ArrayList<>());
                replies.get(id).add(task);
            }
        }
        String query = historyFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (!query.isEmpty()) messages.removeIf(m -> {
            if ((m.optString("authorName") + " " + m.optString("text")).toLowerCase(Locale.ROOT).contains(query)) return false;
            for (JSONObject file : rows(m, "attachments")) if (file.optString("name").toLowerCase(Locale.ROOT).contains(query)) return false;
            List<JSONObject> thread = replies.get(m.optString("id"));
            if (thread != null) for (JSONObject reply : thread) {
                String value = reply.optString("roomAgentName", channelName(reply.optString("targetDeviceId"))) + " " + reply.optString("result");
                if (value.toLowerCase(Locale.ROOT).contains(query)) return false;
            }
            return true;
        });
        if (messages.isEmpty()) transcript.addView(label(query.isEmpty() ? "还没有资料，发个问题开始讨论。" : "没有找到匹配的讨论。", 15, false));
        int start = Math.max(0, messages.size() - visibleCount);
        if (start > 0) transcript.addView(button("查看更早的消息", () -> { visibleCount += 30; render(); }));
        for (int i = start; i < messages.size(); i++) {
            JSONObject m = messages.get(i);
            LinearLayout card = column();
            GradientDrawable bg = new GradientDrawable(); bg.setColor(colors.cardSurface); bg.setCornerRadius(dp(12));
            card.setBackground(bg); card.setPadding(dp(12), dp(8), dp(12), dp(8));
            card.addView(label(m.optString("authorName", "成员"), 14, true));
            if (!m.optString("text").isEmpty()) card.addView(body(m.optString("text")));
            for (JSONObject file : rows(m, "attachments")) {
                String size = android.text.format.Formatter.formatShortFileSize(activity, file.optLong("size"));
                Button open = button("附件 · " + file.optString("name") + " · " + size, this::openProjectFiles);
                open.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                card.addView(open);
            }
            List<JSONObject> thread = replies.get(m.optString("id"));
            if (thread != null) for (JSONObject task : thread) {
                String who = task.optString("roomAgentName", channelName(task.optString("targetDeviceId")));
                TextView head = label("↳ " + who + " · " + taskStatus(task.optString("status")), 13, true);
                head.setTextColor(colors.accent); card.addView(head);
                if (!task.optString("result").isEmpty()) card.addView(body(task.optString("result")));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(8);
            transcript.addView(card, lp);
        }
        scroll.post(() -> {
            if (dialog == null) return;
            if (atBottom) scroll.scrollTo(0, transcript.getHeight()); else scroll.scrollTo(0, oldY);
        });
        updateControls();
    }

    private void pickTargets() {
        final Dialog room = dialog;
        final String openedKey = key;
        List<String> ids = members();
        String[] names = new String[ids.size()]; boolean[] checked = new boolean[ids.size()];
        LinkedHashSet<String> picked = new LinkedHashSet<>(targets);
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            JSONObject agent = catalog.get(id);
            names[i] = channelName(id) + (agent.optBoolean("online") ? "" : " · 离线") + (agent.optBoolean("webSearch") ? " · 可联网" : "");
            checked[i] = picked.contains(id);
        }
        picker = new AlertDialog.Builder(room.getContext()).setTitle("选择回复渠道（最多 4 个）")
            .setMultiChoiceItems(names, checked, (box, i, on) -> {
                String id = ids.get(i);
                if (!on) picked.remove(id);
                else if (picked.size() < 4) picked.add(id);
                else { ((AlertDialog)box).getListView().setItemChecked(i, false); Toast.makeText(activity, "一次最多选择 4 个渠道", Toast.LENGTH_SHORT).show(); }
            }).setNegativeButton("取消", null).setPositiveButton("确定", (box, w) -> {
                if (room != dialog || !room.isShowing() || !openedKey.equals(key)) return;
                targets.clear(); targets.addAll(picked);
                prefs.edit().putStringSet(key + "targets", new LinkedHashSet<>(targets)).apply();
                updateControls();
            }).create();
        picker.setOnDismissListener(box -> { if (picker == box) picker = null; });
        picker.show();
    }

    private void openProjectFiles() {
        android.net.Uri link = android.net.Uri.parse(origin).buildUpon().path("/workspace")
                .appendQueryParameter("project", project.optString("id")).build();
        try { activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, link)); }
        catch (android.content.ActivityNotFoundException e) { status.setText("请安装浏览器以打开项目附件。"); }
    }

    private void updateControls() {
        if (dialog == null || send == null) return;
        boolean locked = outbox != null, writing = requestId.length() > 0 && !action.equals("collab.list");
        draft.setEnabled(!locked && !writing);
        recipients.setEnabled(!locked && !writing && !members().isEmpty());
        recipients.setText(targets.isEmpty() ? "@ 渠道" : "@ " + targets.size() + " 个渠道");
        boolean capable = !targets.isEmpty();
        for (String id : targets) if (!catalog.containsKey(id) || !catalog.get(id).optBoolean("webSearch")) capable = false;
        if (project != null) search.setChecked(capable && prefs.getBoolean(key + "search", false));
        search.setEnabled(capable && !writing && !locked);
        send.setText(locked ? "重试" : "发送");
        send.setEnabled(project != null && ready && requestId.isEmpty() && !draft.getText().toString().trim().isEmpty());
    }

    private void submit() {
        if (!requestId.isEmpty() || project == null) return;
        if (outbox == null) {
            String text = draft.getText().toString().trim();
            if (text.isEmpty()) return;
            try {
                outbox = new JSONObject().put("projectId", project.getString("id")).put("messageId", UUID.randomUUID().toString())
                    .put("text", text).put("targetDeviceIds", new JSONArray(targets));
                if (search.isChecked()) outbox.put("webSearch", true);
            } catch (JSONException e) { throw new IllegalStateException(e); }
            prefs.edit().putString(key + "outbox", outbox.toString()).apply();
        }
        if (project.optString("id").equals(outbox.optString("projectId"))) request("collab.room.send", outbox);
        else { forgetOutbox(false); status.setText("项目已变更，请重新选择渠道并发送。"); updateControls(); }
    }

    private static String taskStatus(String status) {
        switch (status) {
            case "queued": return "排队中";
            case "running": return "正在回复";
            case "completed": return "已回复";
            case "failed": return "回复失败";
            case "cancelled": return "已取消";
            default: return status;
        }
    }
    private static List<JSONObject> rows(JSONObject obj, String field) {
        List<JSONObject> result = new ArrayList<>();
        JSONArray items = obj.optJSONArray(field);
        if (items != null) for (int i = 0; i < items.length(); i++) if (items.optJSONObject(i) != null) result.add(items.optJSONObject(i));
        return result;
    }
    private TextView body(String text) {
        TextView view = label(text, 16, false);
        view.setTextIsSelectable(true); view.setLinkTextColor(colors.accent);
        Linkify.addLinks(view, Linkify.WEB_URLS);
        return view;
    }
    private TextView label(String text, int size, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text); view.setTextSize(size); view.setTextColor(colors.text);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }
    private Button button(String name, Runnable click) {
        Button b = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        b.setText(name); b.setTextColor(colors.accent); b.setAllCaps(false);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setOnClickListener(v -> click.run());
        return b;
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(activity); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(activity); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,-2,1); }
    private int dp(int n) { return activity.dp(n); }
}
