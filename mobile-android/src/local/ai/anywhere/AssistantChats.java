package local.ai.anywhere;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Account-scoped relay conversations. Selecting a computer never changes their routing. */
final class AssistantChats {
    private final MainActivity activity;
    private final SharedPreferences drafts;
    private final Handler handler;
    private final Runnable reload = () -> history(false);
    private final Map<String, JSONObject> turns = new LinkedHashMap<>();
    private DialogUi.Sheet directory;
    private Dialog chat;
    private TextView status;
    private EditText input;
    private Button send;
    private ScrollView scroll;
    private LinearLayout messages;
    private AppPalette palette;
    private JSONArray channels = new JSONArray();
    private String account = "", origin = "", route = "", name = "", draftKey = "";
    private String listId = "", historyId = "", sendId = "", before = "";
    private boolean online, authorized, more, historyLoaded, historyDirty;

    AssistantChats(MainActivity activity) {
        this.activity = activity;
        this.drafts = activity.getSharedPreferences("assistant_chat_drafts", 0);
        this.handler = activity.syncHandler;
    }

    void authenticated(String accountId, String relayOrigin) {
        if (!account.equals(accountId) || !origin.equals(relayOrigin)) forgetAccount();
        account = accountId;
        origin = relayOrigin;
        online = !account.isEmpty() && !origin.isEmpty();
        if (directory != null || chat != null) refreshDirectory();
    }

    void disconnected() {
        online = authorized = false;
        listId = historyId = sendId = "";
        handler.removeCallbacks(reload);
        if (chat != null) {
            status.setText("连接已断开，重新登录后可继续。");
            updateSend();
        }
        if (directory != null) drawDirectory();
    }

    void forgetAccount() {
        destroy();
        online = authorized = false;
        account = origin = listId = "";
        channels = new JSONArray();
    }

    void destroy() {
        closeChat();
        if (directory != null) directory.dismiss();
        directory = null;
        handler.removeCallbacks(reload);
    }

    void resume() {
        if (online && (directory != null || chat != null)) refreshDirectory();
    }

    void pause() {
        handler.removeCallbacks(reload);
    }

    void open() {
        if (directory != null) return;
        directory = activity.popupUi.create("", "助手", "");
        DialogUi.Sheet sheet = directory;
        sheet.dialog.setOnDismissListener(ignored -> { if (directory == sheet) directory = null; });
        drawDirectory();
        sheet.show();
        refreshDirectory();
    }

    private void drawDirectory() {
        if (directory == null) return;
        DialogUi.Sheet sheet = directory;
        sheet.content.removeAllViews();
        sheet.content.addView(activity.popupUi.actionLink("资料聊天室", "团队共享项目", () -> {
            sheet.dismiss();
            activity.openResearchRoom();
        }));
        sheet.content.addView(activity.popupUi.label("私聊助手"));
        if (!online) {
            sheet.content.addView(activity.popupUi.actionLink("连接团队账号", "登录后查看可用助手", () -> {
                sheet.dismiss();
                activity.connection();
            }));
            return;
        }
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            if (channel == null) continue;
            String title = label(channel), id = channel.optString("id");
            String source = channel.optString("nodeName");
            if (source.isEmpty()) source = channel.optString("provider").equals("dot") ? "Dot 事件桥"
                : channel.optString("provider").equals("openai-compatible") ? "模型 API" : "BotArk";
            sheet.content.addView(activity.popupUi.actionLink(title, source, () -> {
                sheet.dismiss();
                openChat(id, title);
            }));
        }
        if (channels.length() == 0) sheet.content.addView(activity.popupUi.label(
                listId.isEmpty() ? "团队尚未开放助手直聊。" : "正在读取助手…"));
        sheet.setSecondary("刷新", this::refreshDirectory);
    }

    private String label(JSONObject channel) {
        String name = channel.optString("name", channel.optString("id"));
        for (int i = 0; i < channels.length(); i++) {
            JSONObject other = channels.optJSONObject(i);
            if (other != null && !other.optString("id").equals(channel.optString("id"))
                    && other.optString("name").equals(name)) return name + " · " + channel.optString("id");
        }
        return name;
    }

    private void refreshDirectory() {
        if (!online || !listId.isEmpty()) return;
        listId = request("direct.channels", new JSONObject());
        if (directory != null) {
            directory.setError("");
            drawDirectory();
        }
    }

    private String request(String action, JSONObject payload) {
        String id = UUID.randomUUID().toString();
        activity.js("directRequest(" + JSONObject.quote(action) + "," + payload + "," + JSONObject.quote(id)
                + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
        return id;
    }

    private void openChat(String id, String title) {
        closeChat();
        route = id;
        name = title;
        authorized = true;
        draftKey = new JSONArray().put(origin).put(account).put(route).toString();
        palette = AppPalette.read(activity);
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        chat = dialog;
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(4), dp(12), dp(8));
        panel.setBackgroundColor(palette.canvasStart);
        panel.setFocusableInTouchMode(true);
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(action("返回", this::backToDirectory));
        TextView heading = labelText(name, 18, palette.text);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(action("刷新", () -> { refreshDirectory(); }));
        panel.addView(top);
        status = labelText("正在读取聊天记录…", 13, palette.muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(status);
        scroll = new ScrollView(activity);
        messages = new LinearLayout(activity);
        messages.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(messages);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        input = activity.popupUi.field("给 " + name + " 发送消息…", drafts.getString("draft:" + draftKey, ""), true);
        input.setMaxLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64000)});
        send = action("发送", this::sendMessage);
        LinearLayout composer = new LinearLayout(activity);
        composer.setGravity(Gravity.BOTTOM);
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        composer.addView(send);
        panel.addView(composer);
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void afterTextChanged(Editable text) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (draftKey.isEmpty()) return;
                if (s.length() == 0) drafts.edit().remove("draft:" + draftKey).apply();
                else drafts.edit().putString("draft:" + draftKey, s.toString()).apply();
                updateSend();
            }
        });
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        palette.applySystemBars(window);
        dialog.setOnCancelListener(ignored -> { closeChat(); open(); });
        dialog.show();
        panel.requestFocus();
        updateSend();
        history(false);
    }

    private int dp(int value) { return activity.dp(value); }

    private TextView labelText(String text, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(dp(4), dp(5), dp(4), dp(5));
        return view;
    }

    private Button action(String name, Runnable run) {
        Button button = new Button(activity);
        button.setText(name);
        button.setAllCaps(false);
        button.setTextColor(palette.text);
        button.setOnClickListener(v -> run.run());
        return button;
    }

    private void backToDirectory() { closeChat(); open(); }

    private void closeChat() {
        handler.removeCallbacks(reload);
        if (chat != null) chat.dismiss();
        chat = null;
        route = name = draftKey = historyId = sendId = before = "";
        turns.clear();
        historyLoaded = historyDirty = more = authorized = false;
    }

    private void history(boolean older) {
        if (chat == null || !online || !authorized || !activity.foreground) return;
        if (!historyId.isEmpty()) { if (!older) historyDirty = true; return; }
        JSONObject data = new JSONObject();
        try {
            data.put("channelId", route);
            before = "";
            if (older && more && !turns.isEmpty()) {
                before = sorted().get(0).optString("clientMessageId");
                data.put("before", before);
            }
        } catch (JSONException e) { throw new IllegalStateException(e); }
        historyId = request("direct.history", data);
    }

    private List<JSONObject> sorted() {
        List<JSONObject> rows = new ArrayList<>(turns.values());
        rows.sort(Comparator.comparingLong((JSONObject item) -> item.optLong("createdAt"))
                .thenComparing(item -> item.optString("clientMessageId")));
        return rows;
    }

    private void sendMessage() {
        if (!send.isEnabled()) return;
        String text = input.getText().toString();
        String id = drafts.getString("out:" + draftKey, "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            drafts.edit().putString("out:" + draftKey, id).putString("draft:" + draftKey, text).apply();
        }
        try {
            sendId = request("direct.send", new JSONObject().put("channelId", route)
                    .put("clientMessageId", id).put("text", text));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        status.setText("正在发送…");
        updateSend();
    }

    private void updateSend() {
        if (chat == null || send == null || input == null) return;
        boolean uncertain = drafts.contains("out:" + draftKey);
        input.setEnabled(!uncertain && authorized);
        send.setText(uncertain && sendId.isEmpty() ? "重试发送" : "发送");
        send.setEnabled(online && authorized && historyLoaded && sendId.isEmpty()
                && !input.getText().toString().trim().isEmpty()
                && !turns.values().stream().anyMatch(row -> "pending".equals(row.optString("status"))));
    }

    void event(JSONObject e) {
        if (!online || !account.equals(e.optString("teamAccountId")) || !origin.equals(e.optString("relayOrigin"))) return;
        String channel = e.optString("channelId");
        if (e.optString("type").equals("directChanged")) {
            if (channel.isEmpty()) { if (chat != null || directory != null) refreshDirectory(); }
            else if (chat != null && route.equals(channel)) history(false);
            return;
        }
        String id = e.optString("requestId"), error = e.optString("error");
        JSONObject data = e.optJSONObject("data");
        if (!listId.isEmpty() && id.equals(listId)) {
            listId = "";
            if (!e.optBoolean("ok") || data == null || !account.equals(data.optString("accountId"))) {
                if (directory != null) directory.setError("读取助手失败 · " + error);
                if (chat != null) { status.setText("读取助手失败 · " + error); updateSend(); }
                return;
            }
            channels = data.optJSONArray("channels");
            if (channels == null) channels = new JSONArray();
            drawDirectory();
            if (chat != null) {
                boolean found = false;
                for (int i = 0; i < channels.length(); i++) {
                    JSONObject item = channels.optJSONObject(i);
                    if (item != null && route.equals(item.optString("id"))) { found = true; break; }
                }
                if (!found) {
                    backToDirectory();
                    directory.setError("该助手已从直聊列表移除。");
                } else {
                    authorized = true;
                    updateSend();
                    history(false);
                }
            }
            return;
        }
        if (chat == null || !route.equals(channel)) return;
        if (!sendId.isEmpty() && id.equals(sendId)) {
            sendId = "";
            if (e.optBoolean("ok") && data != null && data.optJSONObject("turn") != null) {
                JSONObject row = data.optJSONObject("turn");
                turns.put(row.optString("clientMessageId"), row);
                reconcile();
                render(false);
                history(false);
            } else {
                if (!error.equals("direct_delivery_unknown")) drafts.edit().remove("out:" + draftKey).apply();
                status.setText("发送未确认 · " + error);
                if (error.equals("direct_channel_unavailable")) refreshDirectory();
                else if (error.equals("direct_delivery_unknown")) history(false);
            }
            updateSend();
        } else if (!historyId.isEmpty() && id.equals(historyId)) {
            historyId = "";
            boolean older = !before.isEmpty();
            if (e.optBoolean("ok") && data != null) {
                JSONArray page = data.optJSONArray("turns");
                if (page == null) return;
                // A disjoint latest page starts a fresh window; its older cursor can fill the gap.
                boolean overlaps = false;
                for (int i = 0; i < page.length(); i++) {
                    JSONObject row = page.optJSONObject(i);
                    if (row != null && turns.containsKey(row.optString("clientMessageId"))) overlaps = true;
                }
                if (!older && !overlaps) { turns.clear(); more = data.optBoolean("hasMore"); }
                else more = older ? data.optBoolean("hasMore") : more && data.optBoolean("hasMore");
                for (int i = 0; i < page.length(); i++) {
                    JSONObject row = page.optJSONObject(i);
                    if (row != null) turns.put(row.optString("clientMessageId"), row);
                }
                historyLoaded = true;
                reconcile();
                render(older);
            } else {
                status.setText("读取聊天记录失败 · " + error);
                if (error.equals("direct_channel_unavailable")) { authorized = false; refreshDirectory(); }
            }
            updateSend();
            if (historyDirty) { historyDirty = false; history(false); }
        }
    }

    private void reconcile() {
        String submitted = drafts.getString("out:" + draftKey, "");
        if (!submitted.isEmpty() && turns.containsKey(submitted)) {
            drafts.edit().remove("out:" + draftKey).apply();
            input.setText("");
        }
    }

    private void render(boolean older) {
        final ScrollView current = scroll;
        int oldHeight = messages.getHeight(), oldY = current.getScrollY();
        boolean following = !current.canScrollVertically(1) || oldY + current.getHeight() + dp(40) >= oldHeight;
        messages.removeAllViews();
        if (more) messages.addView(action("查看更早的消息", () -> history(true)));
        boolean pending = false;
        for (JSONObject row : sorted()) {
            addBody("你", row.optString("text"), true);
            String state = row.optString("status");
            pending |= state.equals("pending");
            String reply = state.equals("completed") ? row.optString("reply") : state.equals("pending")
                    ? "正在回复…" : "回复失败 · " + row.optString("error");
            addBody(name, reply, false);
        }
        status.setText(drafts.contains("out:" + draftKey) && sendId.isEmpty() ? "尚未查到发送回执，可用原消息重试。"
                : turns.isEmpty() ? "还没有消息" : "一对一直聊");
        current.post(() -> { if (chat != null && current == scroll)
            current.scrollTo(0, older ? oldY + messages.getHeight() - oldHeight : following ? messages.getHeight() : oldY);
        });
        handler.removeCallbacks(reload);
        if (pending && activity.foreground) handler.postDelayed(reload, 6000);
    }

    private void addBody(String who, String text, boolean own) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(4), dp(10), dp(6));
        card.setBackgroundColor(own ? palette.userBubble : palette.assistantBubble);
        card.addView(labelText(who, 12, own ? palette.onAccent : palette.muted));
        TextView message = labelText(text, 16, own ? palette.onAccent : palette.text);
        message.setTextIsSelectable(true);
        card.addView(message);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(6);
        messages.addView(card, layout);
    }
}
