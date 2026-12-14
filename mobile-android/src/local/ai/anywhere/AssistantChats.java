package local.ai.anywhere;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Account-scoped relay conversations. Selecting a computer never changes their routing. */
final class AssistantChats {
    private static final String[] STARTER_PROMPTS = {
            "帮我总结一下今天的重点",
            "用简单易懂的方式解释一个概念",
            "帮我拆解一个可执行的行动清单"
    };

    private final MainActivity activity;
    private final SharedPreferences drafts;
    private final Handler handler;
    private final Runnable reload = () -> history(false);
    private final Map<String, JSONObject> turns = new LinkedHashMap<>();
    private DialogUi.Sheet directory;
    private Dialog chat;
    private TextView headerSubtitle;
    private TextView status;
    private EditText input;
    private BorderBeamCard composerCard;
    private SendFlightButton send;
    private ScrollView scroll;
    private LinearLayout messages;
    private AppPalette palette;
    private JSONArray channels = new JSONArray();
    private String account = "", origin = "", route = "", name = "", draftKey = "";
    private String listId = "", historyId = "", sendId = "", before = "";
    private boolean online, authorized, more, historyLoaded, historyDirty;
    private long connectionVersion;
    private String diagnosticTurnId = "";
    private boolean diagnosticReplyHandled;

    AssistantChats(MainActivity activity) {
        this.activity = activity;
        this.drafts = activity.getSharedPreferences("assistant_chat_drafts", 0);
        this.handler = activity.syncHandler;
    }

    void authenticated(String accountId, String relayOrigin) {
        endDiagnostic();
        connectionVersion++;
        if (!account.equals(accountId) || !origin.equals(relayOrigin)) forgetAccount();
        account = accountId;
        origin = relayOrigin;
        online = !account.isEmpty() && !origin.isEmpty();
        if (directory != null || chat != null) refreshDirectory();
    }

    void disconnected() {
        endDiagnostic();
        connectionVersion++;
        online = authorized = false;
        listId = historyId = sendId = "";
        handler.removeCallbacks(reload);
        if (chat != null) {
            setSubtitle("连接已断开");
            showBanner("连接已断开，重新登录后可继续对话。", true);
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
        directory = activity.popupUi.create("直聊与协作", "助手与聊天室", "经加密中继直接对话，不受当前电脑连接影响。");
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
        sheet.content.addView(activity.popupUi.label("团队共享"));
        sheet.content.addView(activity.popupUi.actionLink("资料聊天室", "共享项目讨论 · 多渠道联网查资料与协同回复", () -> {
            sheet.dismiss();
            activity.openResearchRoom();
        }));
        sheet.content.addView(activity.popupUi.actionLink("三省六部聊天室", "进入团队的三省六部项目，按职责点名 Bot", () -> {
            sheet.dismiss();
            activity.openCourtRoom();
        }));
        String countHint = online && channels.length() > 0 ? "私聊助手 · " + channels.length() + " 位可用" : "私聊助手";
        sheet.content.addView(activity.popupUi.label(countHint));
        if (!online) {
            sheet.content.addView(activity.popupUi.actionLink("连接团队账号", "登录后查看可用的私聊助手与聊天室", () -> {
                sheet.dismiss();
                activity.connection();
            }));
            return;
        }
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            if (channel == null) continue;
            String title = label(channel), id = channel.optString("id");
            String source = channelSubtitle(channel);
            sheet.content.addView(activity.popupUi.actionLink(title, source, () -> {
                sheet.dismiss();
                openChat(id, title);
            }));
        }
        if (channels.length() == 0) sheet.content.addView(activity.popupUi.label(
                listId.isEmpty() ? "团队尚未开放助手直聊，可在网页端工作台启用。" : "正在读取可用助手…"));
        sheet.setSecondary("刷新", this::refreshDirectory);
    }

    private static String channelSubtitle(JSONObject channel) {
        String node = channel.optString("nodeName").trim();
        String provider = channel.optString("provider");
        String kind = "dot".equals(provider) ? "Dot 事件桥"
                : "openai-compatible".equals(provider) ? "模型 API"
                : "botark-muse".equals(provider) ? "BotArk · Muse"
                : "botark-dot".equals(provider) ? "BotArk · Dot"
                : "BotArk";
        return node.isEmpty() ? kind : kind + " · " + node;
    }

    private String label(JSONObject channel) {
        String channelName = channel.optString("name", channel.optString("id"));
        for (int i = 0; i < channels.length(); i++) {
            JSONObject other = channels.optJSONObject(i);
            if (other != null && !other.optString("id").equals(channel.optString("id"))
                    && other.optString("name").equals(channelName)) return channelName + " · " + channel.optString("id");
        }
        return channelName;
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

        ChatSurfaceUi.Screen screen = ChatSurfaceUi.createFullscreen(activity, palette);
        Dialog dialog = screen.dialog;
        LinearLayout panel = screen.root;
        chat = dialog;

        // Top navigation bar
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button backBtn = ChatSurfaceUi.headerIconButton(activity, palette, UiIcon.Shape.BACK, "返回助手列表", false, this::backToDirectory);
        top.addView(backBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView avatar = ChatSurfaceUi.avatarBadge(activity, name, palette.selectedSurface, palette.accent, 34);
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        avatarLp.setMarginStart(dp(10));
        top.addView(avatar, avatarLp);

        LinearLayout titleBox = new LinearLayout(activity);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(activity);
        heading.setText(name);
        heading.setTextSize(17);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(palette.text);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setIncludeFontPadding(false);
        titleBox.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        headerSubtitle = new TextView(activity);
        headerSubtitle.setText("一对一直聊");
        headerSubtitle.setTextSize(12);
        headerSubtitle.setTextColor(palette.muted);
        headerSubtitle.setSingleLine();
        headerSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        headerSubtitle.setIncludeFontPadding(false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(2);
        titleBox.addView(headerSubtitle, subLp);

        LinearLayout.LayoutParams titleBoxLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleBoxLp.setMarginStart(dp(10));
        titleBoxLp.setMarginEnd(dp(8));
        top.addView(titleBox, titleBoxLp);

        Button refreshBtn = ChatSurfaceUi.headerIconButton(activity, palette, UiIcon.Shape.REFRESH, "刷新记录", false, () -> {
            showBanner("正在同步最新聊天记录…", false);
            refreshDirectory();
            history(false);
        });
        top.addView(refreshBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(-1, -2);
        topLp.bottomMargin = dp(6);
        panel.addView(top, topLp);

        // Conditional status banner (hidden when calm & healthy)
        status = new TextView(activity);
        status.setTextSize(12.5f);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.bottomMargin = dp(6);
        panel.addView(status, statusLp);
        showBanner("正在读取聊天记录…", false);

        // Transcript scroll view
        scroll = new ScrollView(activity);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setClipToPadding(false);
        messages = new LinearLayout(activity);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(0, dp(4), 0, dp(10));
        scroll.addView(messages, new ScrollView.LayoutParams(-1, -2));
        scroll.addOnLayoutChangeListener((view, left, topY, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int oldHeight = oldBottom - oldTop;
            if (oldHeight > bottom - topY && messages.getHeight() - scroll.getScrollY() - oldHeight < dp(120)) {
                scroll.scrollTo(0, Math.max(0, messages.getHeight() - scroll.getHeight()));
            }
        });
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Frosted composer pane matching MainActivity
        composerCard = new BorderBeamCard(activity);
        composerCard.setOrientation(LinearLayout.HORIZONTAL);
        composerCard.setGravity(Gravity.BOTTOM);
        composerCard.setPadding(dp(14), dp(6), dp(6), dp(6));
        composerCard.setElevation(0f);
        ChatSurfaceUi.styleComposerCard(activity, composerCard, palette, false);

        input = new EditText(activity);
        input.setHint("给 " + name + " 发消息…");
        input.setText(drafts.getString("draft:" + draftKey, ""));
        input.setSelection(input.length());
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.hint);
        input.setHighlightColor(palette.highlight);
        input.setTextSize(16);
        input.setMinLines(1);
        input.setMaxLines(5);
        input.setMinHeight(dp(44));
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setPadding(dp(2), dp(8), dp(8), dp(8));
        input.setBackground(null);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64000)});
        ChatSurfaceUi.styleCursor(activity, input, palette);
        input.setOnFocusChangeListener((view, focused) -> {
            ChatSurfaceUi.styleComposerCard(activity, composerCard, palette, focused);
            if (focused && scroll != null && messages.getHeight() - scroll.getScrollY() - scroll.getHeight() < dp(140)) {
                scroll.post(() -> scroll.scrollTo(0, Math.max(0, messages.getHeight() - scroll.getHeight())));
            }
        });
        composerCard.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));

        send = ChatSurfaceUi.createSendButton(activity, palette, this::sendMessage);
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(-2, dp(44));
        sendLp.setMarginStart(dp(4));
        composerCard.addView(send, sendLp);

        LinearLayout.LayoutParams composerLp = new LinearLayout.LayoutParams(-1, -2);
        composerLp.topMargin = dp(4);
        panel.addView(composerCard, composerLp);

        panel.addOnLayoutChangeListener((view, left, topY, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int maxLines = bottom - topY < dp(420) ? 2 : 5;
            if (input != null && input.getMaxLines() != maxLines) input.setMaxLines(maxLines);
        });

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

        dialog.setOnCancelListener(ignored -> { closeChat(); open(); });
        dialog.show();
        panel.requestFocus();
        updateSend();
        history(false);
    }

    private int dp(int value) { return activity.dp(value); }

    private void setSubtitle(String text) {
        if (headerSubtitle != null && !text.contentEquals(headerSubtitle.getText())) headerSubtitle.setText(text);
    }

    private void showBanner(String message, boolean error) {
        if (status == null) return;
        if (message == null || message.trim().isEmpty()) {
            status.setVisibility(View.GONE);
            return;
        }
        status.setText(message);
        ChatSurfaceUi.styleBanner(activity, status, palette, error);
        status.setVisibility(View.VISIBLE);
    }

    private void backToDirectory() { closeChat(); open(); }

    private void closeChat() {
        activity.phoneWebSearch.cancelOwner(chat);
        activity.wechatMessages.cancelOwner(chat);
        endDiagnostic();
        handler.removeCallbacks(reload);
        if (chat != null) chat.dismiss();
        chat = null;
        headerSubtitle = null;
        status = null;
        input = null;
        composerCard = null;
        send = null;
        scroll = null;
        messages = null;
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
        if (send == null || !send.isEnabled()) return;
        String text = input.getText().toString();
        String id = drafts.getString("out:" + draftKey, "");
        if(id.isEmpty() && NativeWorkspaces.matches(text)){
            Dialog owner=chat;String key=draftKey;
            endDiagnostic();
            activity.workspaces.handle(text,"assistant:"+key,()->chat==owner&&owner.isShowing()&&key.equals(draftKey),result->showBanner(result,false));return;
        }
        if (id.isEmpty() && PhoneWebSearch.recognizes(text)) {
            Dialog owner = chat; String key = draftKey;
            endDiagnostic();
            activity.phoneWebSearch.fromComposer(text, owner, () -> chat == owner && owner.isShowing() && key.equals(draftKey), result -> showBanner(result, false));
            return;
        }
        if (id.isEmpty() && PhoneMessageRequest.recognizes(text)) {
            Dialog owner = chat; String key = draftKey;
            endDiagnostic();
            activity.wechatMessages.fromComposer(text, owner, () -> chat == owner && owner.isShowing()
                    && key.equals(draftKey), result -> {
                if (result.status == WechatMessageAccessibilityService.Status.SENT_IN_UI && input != null
                        && text.equals(input.getText().toString())) input.setText("");
                showBanner(result.text, result.status != WechatMessageAccessibilityService.Status.SENT_IN_UI);
                updateSend();
            });
            return;
        }
        List<JSONObject> history = sorted();
        String previousUser = history.isEmpty() ? "" : ChatDiagnosticSession.visibleText(history.get(history.size() - 1).optString("text"));
        boolean startDiagnostic = id.isEmpty() && LocalAgentPhoneTask.goal(text) == null && ChatDiagnosticSession.matches(text, previousUser);
        Dialog currentChat = chat;
        String currentDraftKey = draftKey;
        long currentConnection = connectionVersion;
        BooleanSupplier stillCurrent = () -> chat == currentChat && online && authorized
                && currentConnection == connectionVersion && currentDraftKey.equals(draftKey)
                && send != null && send.isEnabled() && sendId.isEmpty()
                && input != null && text.equals(input.getText().toString());
        Consumer<String> submit = message -> {
            if (!stillCurrent.getAsBoolean()) return;
            String clientId = id.isEmpty() ? UUID.randomUUID().toString() : id;
            boolean diagnostic = startDiagnostic || (!id.isEmpty() && id.equals(diagnosticTurnId));
            sendPrepared(clientId, message, !id.isEmpty() && drafts.getBoolean("outKeepDraft:" + draftKey, false), diagnostic);
        };
        // A delivery-unknown retry must keep both its id and the original diagnostic sample.
        if (!id.isEmpty()) submit.accept(drafts.getString("outText:" + draftKey, text));
        else {
            endDiagnostic();
            if (startDiagnostic) submit.accept(activity.diagnosticSession.begin("direct:" + draftKey, text, previousUser));
            else PhoneChatQuery.prepare(activity, text, stillCurrent, submit);
        }
    }

    private void sendPrepared(String clientId, String message, boolean keepDraft, boolean diagnostic) {
        drafts.edit().putString("out:" + draftKey, clientId).putString("outText:" + draftKey, message)
                .putBoolean("outKeepDraft:" + draftKey, keepDraft)
                .putString("draft:" + draftKey, input.getText().toString()).apply();
        if (diagnostic) {
            diagnosticTurnId = clientId;
            diagnosticReplyHandled = false;
        }
        try {
            sendId = request("direct.send", new JSONObject().put("channelId", route)
                    .put("clientMessageId", clientId).put("text", message));
            if (!keepDraft) send.begin(clientId,input,input.getText().toString());
        } catch (JSONException e) { throw new IllegalStateException(e); }
        setSubtitle("正在发送…");
        showBanner("正在发送消息…", false);
        updateSend();
    }

    private void endDiagnostic() {
        diagnosticTurnId = "";
        diagnosticReplyHandled = false;
        if (!draftKey.isEmpty()) activity.diagnosticSession.end("direct:" + draftKey);
    }

    private void diagnosticReply() {
        if (diagnosticTurnId.isEmpty() || diagnosticReplyHandled) return;
        JSONObject row = turns.get(diagnosticTurnId);
        if (row == null || "pending".equals(row.optString("status"))) return;
        if (!"completed".equals(row.optString("status"))) { endDiagnostic(); return; }
        diagnosticReplyHandled = true;
        String turnId = diagnosticTurnId, key = draftKey;
        Dialog currentChat = chat;
        long currentConnection = connectionVersion;
        BooleanSupplier current = () -> chat == currentChat && online && authorized
                && currentConnection == connectionVersion && key.equals(draftKey)
                && turnId.equals(diagnosticTurnId) && sendId.isEmpty() && !drafts.contains("out:" + key);
        activity.diagnosticSession.reply("direct:" + key, turnId, row.optString("reply"), current, result -> {
            if (current.getAsBoolean()) sendPrepared(UUID.randomUUID().toString(), result, true, true);
        });
    }

    private void updateSend() {
        if (chat == null || send == null || input == null) return;
        boolean uncertain = drafts.contains("out:" + draftKey);
        boolean retryMode = uncertain && sendId.isEmpty();
        input.setEnabled(!uncertain);
        boolean pendingTurn = turns.values().stream().anyMatch(row -> "pending".equals(row.optString("status")));
        composerCard.setTaskRunning(online && authorized && pendingTurn);
        boolean enabled = online && authorized && historyLoaded && sendId.isEmpty()
                && (uncertain || !input.getText().toString().trim().isEmpty())
                && !pendingTurn;
        if (!uncertain && sendId.isEmpty() && (PhoneMessageRequest.recognizes(input.getText().toString()) || PhoneWebSearch.recognizes(input.getText().toString()) || NativeWorkspaces.matches(input.getText().toString()))) enabled = true;
        send.setEnabled(enabled);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) send.getLayoutParams();
        int desiredWidth = retryMode ? -2 : dp(44);
        if (lp != null && lp.width != desiredWidth) {
            lp.width = desiredWidth;
            send.setLayoutParams(lp);
        }
        ChatSurfaceUi.styleSendButton(activity, send, palette, enabled, retryMode);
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
                String friendly = ChatSurfaceUi.friendlyError(error);
                if (directory != null) directory.setError("读取助手失败 · " + friendly);
                if (chat != null) { showBanner("读取助手失败 · " + friendly, true); updateSend(); }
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
                    if (directory != null) directory.setError("该助手已从直聊列表移除。");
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
                rememberTurn(row);
                reconcile();
                render(false);
                history(false);
            } else {
                if (!"direct_delivery_unknown".equals(error)) {
                    send.reject(drafts.getString("out:" + draftKey, ""));
                    drafts.edit().remove("out:" + draftKey).remove("outText:" + draftKey)
                            .remove("outKeepDraft:" + draftKey).apply();
                    endDiagnostic();
                }
                showBanner(ChatSurfaceUi.friendlyError(error), !"direct_delivery_unknown".equals(error));
                if ("direct_channel_unavailable".equals(error)) refreshDirectory();
                else if ("direct_delivery_unknown".equals(error)) history(false);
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
                    if (row != null) rememberTurn(row);
                }
                historyLoaded = true;
                reconcile();
                render(older);
            } else {
                showBanner("读取聊天记录失败 · " + ChatSurfaceUi.friendlyError(error), true);
                if ("direct_channel_unavailable".equals(error)) { authorized = false; endDiagnostic(); refreshDirectory(); }
            }
            updateSend();
            if (historyDirty) { historyDirty = false; history(false); }
        }
        diagnosticReply();
    }

    private void rememberTurn(JSONObject turn) {
        String id = turn.optString("clientMessageId");
        turns.put(id, turn);
        if (send != null && "failed".equals(turn.optString("status"))) send.reject(id);
    }

    private void reconcile() {
        String submitted = drafts.getString("out:" + draftKey, "");
        if (!submitted.isEmpty() && turns.containsKey(submitted)) {
            boolean keepDraft = drafts.getBoolean("outKeepDraft:" + draftKey, false);
            drafts.edit().remove("out:" + draftKey).remove("outText:" + draftKey)
                    .remove("outKeepDraft:" + draftKey).apply();
            if (input != null && !keepDraft) input.setText("");
        }
    }

    private void render(boolean older) {
        if (chat == null || scroll == null || messages == null) return;
        final ScrollView current = scroll;
        int oldHeight = messages.getHeight(), oldY = current.getScrollY();
        boolean following = messages.getChildCount() == 0
                || !current.canScrollVertically(1)
                || oldY + current.getHeight() + dp(40) >= oldHeight;
        messages.removeAllViews();

        if (more) {
            Button loadOlder = ChatSurfaceUi.pillButton(activity, palette, "查看更早的消息", false, false, () -> history(true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(4);
            lp.bottomMargin = dp(10);
            messages.addView(loadOlder, lp);
        }

        List<JSONObject> ordered = sorted();
        boolean pending = false;
        if (ordered.isEmpty()) {
            addEmptyState();
        } else {
            for (JSONObject row : ordered) {
                long createdAt = row.optLong("createdAt", 0L);
                addUserBubble(ProcessDisplay.user(ChatDiagnosticSession.visibleText(row.optString("text")), activity.showFullProcess()), createdAt, row);
                String state = row.optString("status");
                pending |= "pending".equals(state);
                addAssistantBubble(state, ProcessDisplay.reply(row.optString("reply"), activity.showFullProcess()), row.optString("error"),
                        row.optLong("completedAt", createdAt));
                if ("failed".equals(state)) {
                    messages.addView(ChatSurfaceUi.pillButton(activity, palette, "放回输入框", false, false, () -> {
                        if (input.length() != 0 || drafts.contains("out:" + draftKey)) {
                            showBanner("请先处理输入框的草稿或待确认的消息。", false);
                            return;
                        }
                        input.setText(ChatDiagnosticSession.visibleText(row.optString("text")));
                        input.setSelection(input.length());
                        showBanner("已放回输入框。请核对原会话后再发送，避免重复执行。", false);
                    }), new LinearLayout.LayoutParams(-2, -2));
                }
            }
        }

        if (drafts.contains("out:" + draftKey) && sendId.isEmpty()) {
            setSubtitle("发送待确认");
            showBanner("尚未查到发送回执，可点击右侧「重试」重新投递原消息。", false);
        } else if (pending) {
            setSubtitle("正在回复…");
            showBanner("", false);
        } else {
            setSubtitle(ordered.isEmpty() ? "一对一直聊 · 就绪" : "一对一直聊 · " + ordered.size() + " 轮对话");
            showBanner("", false);
        }

        current.post(() -> {
            if (chat != null && current == scroll) {
                current.scrollTo(0, older
                        ? Math.max(0, oldY + messages.getHeight() - oldHeight)
                        : following ? Math.max(0, messages.getHeight() - current.getHeight()) : oldY);
            }
        });
        handler.removeCallbacks(reload);
        if (pending && activity.foreground) handler.postDelayed(reload, 6000);
    }

    private void addEmptyState() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(12), dp(28), dp(12), dp(20));

        TextView bigAvatar = ChatSurfaceUi.avatarBadge(activity, name, palette.panelSurface, palette.glow, 52);
        bigAvatar.setBackground(ChatSurfaceUi.rounded(activity, palette.panelSurface, palette.rim, DesignTokens.RADIUS_ICON_TILE));
        box.addView(bigAvatar, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(activity);
        title.setText(name);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(palette.text);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(12);
        box.addView(title, titleLp);

        TextView hint = new TextView(activity);
        hint.setText("一对一私聊 · 直接发消息或点下方示例快速开始");
        hint.setTextSize(13);
        hint.setTextColor(palette.muted);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = dp(6);
        hintLp.bottomMargin = dp(16);
        box.addView(hint, hintLp);

        for (String prompt : STARTER_PROMPTS) {
            Button chip = ChatSurfaceUi.pillButton(activity, palette, prompt, false, false, () -> {
                if (input == null || !input.isEnabled()) return;
                input.setText(prompt);
                input.setSelection(prompt.length());
                input.requestFocus();
            });
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-1, -2);
            chipLp.bottomMargin = dp(8);
            box.addView(chip, chipLp);
        }

        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(-1, -2);
        boxLp.topMargin = dp(20);
        messages.addView(box, boxLp);
    }

    private void addUserBubble(String text, long createdAt, JSONObject turn) {
        if (text == null || text.isEmpty()) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ChatSurfaceUi.bubble(activity, palette, true));
        send.arrive(turn.optString("clientMessageId"), card);
        card.setPadding(dp(15), dp(10), dp(15), dp(10));

        TextView body = new TextView(activity);
        body.setTextSize(15.5f);
        body.setTextColor(palette.userText);
        body.setLineSpacing(dp(3), 1.05f);
        body.setTextIsSelectable(true);
        body.setHighlightColor(palette.highlight);
        ReplyText.applyLinks(activity, body, text, palette.isObsidianMist ? palette.glow : palette.userText);
        card.addView(body, new LinearLayout.LayoutParams(-2, -2));

        long receivedAt = turn.optLong("receivedAt");
        boolean received = receivedAt > 0 || "completed".equals(turn.optString("status"));
        MessageReceipt.append(card, ChatSurfaceUi.formatTime(createdAt), received,
                received ? (receivedAt > 0 ? receivedAt : turn.optLong("updatedAt")) : createdAt, palette.userMeta,
                "completed".equals(turn.optString("status")) ? "已完成" : "failed".equals(turn.optString("status"))
                ? "⚠ 需要处理" : received ? "◉ 执行中" : "");

        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
        layout.gravity = Gravity.END;
        layout.setMarginStart(dp(48));
        layout.topMargin = dp(4);
        layout.bottomMargin = dp(8);
        messages.addView(card, layout);
    }

    private void addAssistantBubble(String state, String reply, String error, long timestamp) {
        boolean pending = "pending".equals(state);
        boolean failed = !"completed".equals(state) && !pending;
        ReplyColors replyColors = new ReplyColors(palette.assistantBubble, palette.text, palette.accent,
                palette.secondaryAccent);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        if (failed) {
            card.setBackground(ChatSurfaceUi.rounded(activity, palette.errorSurface, palette.errorBorder, 18));
        } else {
            card.setBackground(ChatSurfaceUi.bubble(activity, palette, false));
        }
        card.setPadding(dp(14), dp(10), dp(14), dp(11));

        // Meta header: mini avatar + name + status badge + time
        LinearLayout metaRow = new LinearLayout(activity);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView miniAvatar = ChatSurfaceUi.avatarBadge(activity, name,
                failed ? ChatSurfaceUi.withAlpha(palette.error, 38) : palette.selectedSurface,
                failed ? palette.error : replyColors.primary, 22);
        metaRow.addView(miniAvatar, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView who = new TextView(activity);
        who.setText(name);
        who.setTextSize(12.5f);
        who.setTypeface(Typeface.DEFAULT_BOLD);
        who.setTextColor(failed ? palette.error : replyColors.primary);
        who.setSingleLine();
        who.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams whoLp = new LinearLayout.LayoutParams(0, -2, 1f);
        whoLp.setMarginStart(dp(8));
        metaRow.addView(who, whoLp);

        if (pending) {
            metaRow.addView(ChatSurfaceUi.statusPill(activity, "思考中",
                    palette.selectedSurface, palette.accent, Color.TRANSPARENT));
        } else if (failed) {
            metaRow.addView(ChatSurfaceUi.statusPill(activity, "失败",
                    ChatSurfaceUi.withAlpha(palette.error, 36), palette.error, Color.TRANSPARENT));
        } else {
            String stamp = ChatSurfaceUi.formatTime(timestamp);
            if (!stamp.isEmpty()) {
                TextView timeView = new TextView(activity);
                timeView.setText(stamp);
                timeView.setTextSize(11);
                timeView.setTextColor(palette.hint);
                metaRow.addView(timeView);
            }
        }
        card.addView(metaRow, new LinearLayout.LayoutParams(-1, -2));

        TextView body = new TextView(activity);
        body.setTextSize(15.5f);
        body.setLineSpacing(dp(4), 1.05f);
        body.setTextIsSelectable(true);
        body.setHighlightColor(palette.highlight);
        if (pending) {
            body.setTextColor(palette.muted);
            body.setText("正在生成回复，请稍候…");
        } else if (failed) {
            body.setTextColor(palette.error);
            body.setText("回复失败：" + ChatSurfaceUi.friendlyError(error));
        } else {
            new ReplyText(reply.isEmpty() ? "（无正文内容）" : reply).apply(activity, body, replyColors);
        }
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(-1, -2);
        bodyLp.topMargin = dp(6);
        card.addView(body, bodyLp);

        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.gravity = Gravity.START;
        layout.setMarginEnd(dp(18));
        layout.topMargin = dp(2);
        layout.bottomMargin = dp(10);
        messages.addView(card, layout);
    }
}
