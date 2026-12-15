package local.ai.anywhere;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The same account-scoped project room used by the web workbench. */
final class ResearchRoomUi {
    private static final String[] REPLY_AGENT_IDS = {"roomBotId", "targetDeviceId", "deviceId", "id"};
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final LinkedHashSet<String> targets = new LinkedHashSet<>();
    private final LinkedHashMap<String, JSONObject> catalog = new LinkedHashMap<>();
    private String account = "", origin = "", key = "", requestId = "", action = "";
    private boolean court;
    private String focusId = "";
    private int focusRound;
    private LinearLayout courtActions;
    private String selectedCourtId = "";
    private List<JSONObject> courtRooms = Collections.emptyList();
    private boolean settingUp, dirty, ready, restoring, searchOn;
    private JSONArray bindings = new JSONArray();
    private int nextBinding, visibleCount;
    private final List<String> bindingErrors = new ArrayList<>();
    private JSONObject directory, project, outbox;
    private String receivingRequest = "";
    private boolean receivingFullBatch;
    private String recipientCatalog = "", previewRequest = "";
    private JSONObject preview;
    private Dialog dialog;
    private DialogUi.Sheet pickerSheet;
    private AppPalette colors;
    private TextView headerSubtitle, status, targetSummary, setupHint;
    private LinearLayout searchBar, setupCard, transcript;
    private BorderBeamCard composer;
    private ScrollView scroll;
    private EditText draft, historyFilter;
    private HorizontalScrollView mentionStrip;
    private LinearLayout mentionChoices;
    private Button searchToggleBtn, clearSearchBtn, setupBtn, recipients, webSearchBtn;
    private SendFlightButton send;
    private final Runnable reload = () -> {
        if (dialog != null && ready && requestId.isEmpty()) requestRoomList();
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
        if (pickerSheet != null) { pickerSheet.dismiss(); pickerSheet = null; }
        if (dialog != null) dialog.dismiss();
        activity.syncHandler.removeCallbacks(reload);
        receivingRequest = "";
    }

    private String accountKey() { return origin + "|" + account + "|"; }

    private String roomName() { return court ? "三省六部聊天室" : ResearchProjectProvisioner.NAME; }

    private void readRoomSettings() {
        targets.clear();
        outbox = null;
        searchOn = false;
        if (key.isEmpty()) return;
        targets.addAll(prefs.getStringSet(key + "targets", Collections.emptySet()));
        searchOn = prefs.getBoolean(key + "search", false);
        String saved = prefs.getString(key + "outbox", "");
        try { outbox = saved.isEmpty() ? null : new JSONObject(saved); }
        catch (JSONException ignored) { outbox = null; }
    }

    private String savedDraft() {
        return key.isEmpty() ? "" : outbox == null ? prefs.getString(key + "draft", "") : outbox.optString("text");
    }

    void open(boolean openCourt) { openThread(openCourt, "", "", 0); }

    void openThread(boolean openCourt, String projectId, String messageId, int round) {
        if (dialog != null) return;
        if (!ready) { activity.notice("请先连接中继并登录团队账号"); return; }
        court = openCourt;
        focusId = messageId;
        focusRound = round;
        selectedCourtId = court ? (projectId.isEmpty() ? prefs.getString(accountKey() + "courtProject", "") : projectId) : "";
        // Restore a court draft only after the directory confirms this project's template.
        key = court ? "" : accountKey();
        readRoomSettings();
        colors = AppPalette.read(activity);
        visibleCount = 30;

        ChatSurfaceUi.Screen screen = ChatSurfaceUi.createFullscreen(activity, colors);
        dialog = screen.dialog;
        LinearLayout page = screen.root;

        // Top navigation bar
        LinearLayout bar = row();
        Button backBtn = ChatSurfaceUi.headerIconButton(activity, colors, UiIcon.Shape.BACK, "返回", false, () -> dialog.dismiss());
        bar.addView(backBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleStack = column();
        titleStack.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText(roomName());
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(colors.text);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setIncludeFontPadding(false);
        titleStack.addView(title, new LinearLayout.LayoutParams(-1, -2));

        headerSubtitle = new TextView(activity);
        headerSubtitle.setText("正在读取项目…");
        headerSubtitle.setTextSize(12);
        headerSubtitle.setTextColor(colors.muted);
        headerSubtitle.setSingleLine();
        headerSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        headerSubtitle.setIncludeFontPadding(false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(2);
        titleStack.addView(headerSubtitle, subLp);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleLp.setMarginStart(dp(10));
        titleLp.setMarginEnd(dp(6));
        bar.addView(titleStack, titleLp);

        searchToggleBtn = ChatSurfaceUi.headerIconButton(activity, colors, UiIcon.Shape.SEARCH, "查找记录", false, this::toggleSearchBar);
        LinearLayout.LayoutParams searchBtnLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        searchBtnLp.setMarginEnd(dp(6));
        bar.addView(searchToggleBtn, searchBtnLp);

        Button refreshBtn = ChatSurfaceUi.headerIconButton(activity, colors, UiIcon.Shape.REFRESH, "刷新", false, () -> {
            showBanner("正在同步" + roomName() + "…", false);
            dirty = true;
            schedule();
        });
        bar.addView(refreshBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, -2);
        barLp.bottomMargin = dp(6);
        page.addView(bar, barLp);
        courtActions = row();
        page.addView(courtActions);

        // Collapsible search pill
        searchBar = row();
        searchBar.setPadding(dp(12), dp(2), dp(6), dp(2));
        searchBar.setBackground(ChatSurfaceUi.rounded(activity, colors.inputSurface, colors.border, 18));
        TextView searchIcon = new TextView(activity);
        searchIcon.setCompoundDrawablesRelative(ChatSurfaceUi.icon(activity, UiIcon.Shape.SEARCH, colors.muted, 16), null, null, null);
        searchBar.addView(searchIcon, new LinearLayout.LayoutParams(-2, -2));

        historyFilter = new EditText(activity);
        historyFilter.setSingleLine();
        historyFilter.setHint("查找问题、回复或来源链接…");
        historyFilter.setTextSize(14.5f);
        historyFilter.setTextColor(colors.text);
        historyFilter.setHintTextColor(colors.hint);
        historyFilter.setHighlightColor(colors.highlight);
        historyFilter.setBackground(null);
        historyFilter.setMinHeight(dp(40));
        historyFilter.setPadding(dp(8), dp(6), dp(6), dp(6));
        historyFilter.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        ChatSurfaceUi.styleCursor(activity, historyFilter, colors);
        historyFilter.setOnFocusChangeListener((v, focused) ->
                searchBar.setBackground(ChatSurfaceUi.rounded(activity,
                        focused ? colors.focusedSurface : colors.inputSurface,
                        focused ? colors.accent : colors.border, 18)));
        searchBar.addView(historyFilter, new LinearLayout.LayoutParams(0, -2, 1f));

        clearSearchBtn = ChatSurfaceUi.pillButton(activity, colors, "×", false, false, () -> historyFilter.setText(""));
        clearSearchBtn.setMinHeight(dp(32));
        clearSearchBtn.setMinimumHeight(dp(32));
        clearSearchBtn.setPadding(dp(10), 0, dp(10), 0);
        clearSearchBtn.setVisibility(View.GONE);
        searchBar.addView(clearSearchBtn, new LinearLayout.LayoutParams(-2, dp(32)));

        searchBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams searchBarLp = new LinearLayout.LayoutParams(-1, -2);
        searchBarLp.bottomMargin = dp(6);
        page.addView(searchBar, searchBarLp);

        historyFilter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                clearSearchBtn.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                if (!restoring && dialog != null && project != null) render();
            }
            public void afterTextChanged(Editable value) {}
        });

        // Conditional status banner
        status = new TextView(activity);
        status.setTextSize(12.5f);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.bottomMargin = dp(6);
        page.addView(status, statusLp);
        showBanner("正在读取项目与渠道…", false);

        // Setup CTA card (only shown when project missing or owner has unbound channels)
        setupCard = column();
        setupCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        setupCard.setBackground(ChatSurfaceUi.rounded(activity, colors.cardSurface, colors.softBorder, 16));
        setupHint = new TextView(activity);
        setupHint.setTextSize(13);
        setupHint.setTextColor(colors.muted);
        setupHint.setLineSpacing(dp(3), 1f);
        setupCard.addView(setupHint, new LinearLayout.LayoutParams(-1, -2));

        setupBtn = ChatSurfaceUi.pillButton(activity, colors, "创建资料项目并加入渠道", true, false, () -> {
            if (court || !requestId.isEmpty()) return;
            settingUp = true;
            bindingErrors.clear();
            showBanner("正在配置资料项目渠道…", false);
            requestRoomList();
        });
        LinearLayout.LayoutParams setupBtnLp = new LinearLayout.LayoutParams(-1, dp(44));
        setupBtnLp.topMargin = dp(10);
        setupCard.addView(setupBtn, setupBtnLp);
        setupCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams setupCardLp = new LinearLayout.LayoutParams(-1, -2);
        setupCardLp.bottomMargin = dp(8);
        page.addView(setupCard, setupCardLp);

        // Discussion transcript
        scroll = new ScrollView(activity);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setClipToPadding(false);
        transcript = column();
        transcript.setPadding(0, dp(2), 0, dp(10));
        scroll.addView(transcript, new ScrollView.LayoutParams(-1, -2));
        scroll.addOnLayoutChangeListener((view, left, topY, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int oldHeight = oldBottom - oldTop;
            if (oldHeight > bottom - topY && transcript.getHeight() - scroll.getScrollY() - oldHeight < dp(120)) {
                scroll.scrollTo(0, Math.max(0, transcript.getHeight() - scroll.getHeight()));
            }
        });
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Frosted composer pane matching MainActivity
        composer = new BorderBeamCard(activity);
        composer.setOrientation(LinearLayout.VERTICAL);
        composer.setPadding(dp(12), dp(8), dp(8), dp(8));
        composer.setElevation(0f);
        ChatSurfaceUi.styleComposerCard(activity, composer, colors, false);

        targetSummary = new TextView(activity);
        targetSummary.setTextSize(12);
        targetSummary.setPadding(dp(4), dp(2), dp(4), dp(4));
        targetSummary.setOnClickListener(ignored -> { if (recipients != null && recipients.isEnabled()) pickTargets(); });
        composer.addView(targetSummary, new LinearLayout.LayoutParams(-1, -2));

        mentionStrip = new HorizontalScrollView(activity);
        mentionStrip.setHorizontalScrollBarEnabled(false);
        mentionChoices = row();
        mentionStrip.addView(mentionChoices);
        mentionStrip.setVisibility(View.GONE);
        composer.addView(mentionStrip, new LinearLayout.LayoutParams(-1, -2));

        draft = new EditText(activity) {
            @Override protected void onSelectionChanged(int start, int end) {
                super.onSelectionChanged(start, end);
                if (court && draft == this && dialog != null && hasFocus()) {
                    post(() -> { if (draft == this && dialog != null) updateControls(); });
                }
            }
        };
        draft.setHint(court ? "输入任务，或用 @兵部 点名…" : "在项目里提问或分享资料…");
        draft.setTextColor(colors.text);
        draft.setHintTextColor(colors.hint);
        draft.setHighlightColor(colors.highlight);
        draft.setTextSize(16);
        draft.setMinLines(1);
        draft.setMaxLines(4);
        draft.setMinHeight(dp(42));
        draft.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        draft.setPadding(dp(4), dp(4), dp(4), dp(6));
        draft.setBackground(null);
        draft.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        draft.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        draft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
        draft.setText(savedDraft());
        draft.setSelection(draft.length());
        ChatSurfaceUi.styleCursor(activity, draft, colors);
        draft.setOnFocusChangeListener((v, focused) -> {
            ChatSurfaceUi.styleComposerCard(activity, composer, colors, focused);
            if (focused && scroll != null && transcript.getHeight() - scroll.getScrollY() - scroll.getHeight() < dp(140)) {
                scroll.post(() -> scroll.scrollTo(0, Math.max(0, transcript.getHeight() - scroll.getHeight())));
            }
        });
        composer.addView(draft, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = row();
        actions.setPadding(0, dp(4), 0, 0);

        recipients = ChatSurfaceUi.pillButton(activity, colors, "@ 渠道 ▾", false, false, this::pickTargets);
        actions.addView(recipients, new LinearLayout.LayoutParams(-2, dp(48)));

        webSearchBtn = ChatSurfaceUi.pillButton(activity, colors, "联网搜索", false, false, () -> {
            if (preview == null || !preview.optBoolean("searchable")) { pickTargets(); return; }
            searchOn = !searchOn;
            prefs.edit().putBoolean(key + "search", searchOn).apply();
            updateControls();
        });
        webSearchBtn.setCompoundDrawablePadding(dp(5));
        LinearLayout.LayoutParams webLp = new LinearLayout.LayoutParams(-2, dp(48));
        webLp.setMarginStart(dp(6));
        actions.addView(webSearchBtn, webLp);

        View spacer = new View(activity);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        send = ChatSurfaceUi.createSendButton(activity, colors, this::submit);
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        sendLp.setMarginStart(dp(6));
        actions.addView(send, sendLp);

        composer.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        composer.setVisibility(View.GONE);
        LinearLayout.LayoutParams composerLp = new LinearLayout.LayoutParams(-1, -2);
        composerLp.topMargin = dp(4);
        page.addView(composer, composerLp);

        page.addOnLayoutChangeListener((view, left, topY, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int maxLines = bottom - topY < dp(420) ? 2 : 4;
            if (draft != null && draft.getMaxLines() != maxLines) draft.setMaxLines(maxLines);
        });

        draft.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!restoring && dialog != null && !key.isEmpty()) prefs.edit().putString(key + "draft", s.toString()).apply();
                updateControls();
            }
            public void afterTextChanged(Editable value) {}
        });

        dialog.setOnDismissListener(x -> {
            if (pickerSheet != null) { pickerSheet.dismiss(); pickerSheet = null; }
            dialog = null;
            activity.syncHandler.removeCallbacks(reload);
            receivingRequest = "";
            requestId = action = "";
            directory = project = null;
            courtRooms = Collections.emptyList();
            key = selectedCourtId = focusId = "";
            focusRound = 0;
            courtActions = null;
            outbox = null;
            targets.clear();
            preview = null;
            recipientCatalog = previewRequest = "";
            dirty = settingUp = false;
            catalog.clear();
            bindingErrors.clear();
        });

        dialog.show();
        page.requestFocus();
        updateControls();
        requestRoomList();
    }

    private void toggleSearchBar() {
        if (searchBar == null || historyFilter == null) return;
        boolean open = searchBar.getVisibility() == View.GONE;
        searchBar.setVisibility(open ? View.VISIBLE : View.GONE);
        ChatSurfaceUi.styleHeaderIconButton(activity, searchToggleBtn, colors, UiIcon.Shape.SEARCH, open);
        if (open) historyFilter.requestFocus();
        else historyFilter.setText("");
    }

    private void showBanner(String message, boolean error) {
        if (status == null) return;
        if (message == null || message.trim().isEmpty()) {
            status.setVisibility(View.GONE);
            return;
        }
        status.setText(message);
        ChatSurfaceUi.styleBanner(activity, status, colors, error);
        status.setVisibility(View.VISIBLE);
    }

    private boolean managed() {
        JSONObject room = project == null ? null : project.optJSONObject("coordinatorRoom");
        return court && room != null && room.optBoolean("managed");
    }

    private void drawCourtActions() {
        courtActions.removeAllViews();
        if (!focusId.isEmpty()) courtActions.addView(ChatSurfaceUi.pillButton(activity, colors,
                "全部讨论", false, true, () -> {
                    focusId = "";
                    focusRound = 0;
                    render();
                    acknowledgeRoomSnapshot();
                }));
        if (!court || project == null) return;
        if (directory.optBoolean("canContinueCourt")) {
            Button button = ChatSurfaceUi.pillButton(activity, colors, managed() ? "托管已开" : "托管设置",
                    false, managed(), this::manageCourt);
            courtActions.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        courtActions.addView(ChatSurfaceUi.pillButton(activity, colors, "成果交付", false, false, () -> {
            dialog.dismiss();
            activity.taskCenter.open(true);
        }), new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void manageCourt() {
        if (project == null || !requestId.isEmpty()) return;
        JSONObject room = project.optJSONObject("coordinatorRoom");
        if (room == null || !room.optString("leadBotId").equals(project.optString("coordinatorId"))) {
            showBanner("请先在网页项目设置里绑定三省六部总指挥。", true);
            return;
        }
        String id = project.optString("id"), lead = room.optString("leadBotId");
        DialogUi.Sheet sheet = activity.popupUi.create("三省六部", "总指挥托管模式",
                "管理员不点名发送时自动拟案、分工、执行与验收。只有工部可在独立工作树内改代码，运行中的任务不切换模式。");
        pickerSheet = sheet;
        sheet.dialog.setOnDismissListener(v -> { if (pickerSheet == sheet) pickerSheet = null; });
        android.widget.CheckBox active = new android.widget.CheckBox(activity);
        active.setText("开启自动托管");
        active.setTextColor(colors.text);
        active.setChecked(managed());
        sheet.content.addView(active);
        EditText path = activity.popupUi.field("执行电脑上的 Git 仓库绝对路径（可选）", room.optString("managedWorkspace"), false);
        path.setEnabled(active.isChecked());
        active.setOnCheckedChangeListener((v, on) -> path.setEnabled(on));
        sheet.content.addView(path);
        sheet.content.addView(activity.popupUi.label("留空使用成员工作目录。修改前请确认仓库属于已授权的协作目录。"));
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.setPrimary("保存", () -> {
            if (project == null || !id.equals(project.optString("id")) || !lead.equals(project.optString("coordinatorId")) ||
                    !requestId.isEmpty()) { sheet.setError("项目已变更或正在刷新，请稍后重试"); return; }
            try {
                JSONObject payload = new JSONObject().put("projectId", id).put("coordinatorId", lead).put("managed", active.isChecked());
                String value = path.getText().toString().trim();
                if (active.isChecked() && !value.isEmpty()) payload.put("managedWorkspace", value);
                sheet.dismiss();
                request("collab.configureCoordinator", payload);
            } catch (JSONException e) { throw new IllegalStateException(e); }
        });
        sheet.show();
    }

    private void continueThread(String messageId, String dispatchId) {
        if (!requestId.isEmpty() || project == null) return;
        String projectId = project.optString("id");
        DialogUi.Sheet sheet = activity.popupUi.create("继续原帖", managed() ? "总指挥托管" : "三省六部",
                "补充下一步要求。沿用原帖上下文，回复会显示在原帖下。");
        pickerSheet = sheet;
        sheet.dialog.setOnDismissListener(v -> { if (pickerSheet == sheet) pickerSheet = null; });
        EditText note = activity.popupUi.field("下一步目标与验收条件", "", true);
        note.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        sheet.content.addView(note);
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.setPrimary("继续原帖", () -> {
            if (project == null || !projectId.equals(project.optString("id")) || !requestId.isEmpty()) {
                sheet.setError("项目已变更或正在刷新，请稍后重试"); return;
            }
            String value = note.getText().toString().trim();
            if (value.isEmpty()) { sheet.setError("请补充下一步要求"); return; }
            try {
                JSONObject params = new JSONObject().put("projectId", projectId).put("messageId", messageId)
                        .put("expectedDispatchId", dispatchId).put("note", value);
                sheet.dismiss();
                request("collab.room.continueCourt", params);
            } catch (JSONException e) { throw new IllegalStateException(e); }
        });
        sheet.show();
    }

    private void requestRoomList() {
        JSONObject scope = new JSONObject();
        if (court && !selectedCourtId.isEmpty()) {
            try { scope.put("projectId", selectedCourtId); }
            catch (JSONException error) { throw new IllegalStateException(error); }
        }
        request("collab.list", scope);
    }

    private void restoreCourt(String id) {
        String nextKey = id.isEmpty() ? "" : accountKey() + "court|" + id + "|";
        if (key.equals(nextKey)) return;
        key = nextKey;
        readRoomSettings();
        preview = null;
        previewRequest = recipientCatalog = "";
        visibleCount = 30;
        restoring = true;
        draft.setText(savedDraft());
        draft.setSelection(draft.length());
        historyFilter.setText("");
        restoring = false;
        scroll.scrollTo(0, 0);
    }

    private void selectCourt(String id) {
        if (!requestId.isEmpty()) return;
        focusId = "";
        focusRound = 0;
        selectedCourtId = id;
        prefs.edit().putString(accountKey() + "courtProject", id).apply();
        project = null;
        restoreCourt("");
        composer.setVisibility(View.GONE);
        transcript.removeAllViews();
        showBanner("正在读取三省六部聊天室…", false);
        requestRoomList();
    }

    private void pickCourt() {
        if (!requestId.isEmpty() || courtRooms.size() < 2) return;
        DialogUi.Sheet sheet = activity.popupUi.create("三省六部聊天室", "选择项目", "");
        pickerSheet = sheet;
        sheet.dialog.setOnDismissListener(ignored -> { if (pickerSheet == sheet) pickerSheet = null; });
        for (JSONObject room : courtRooms) {
            String id = room.optString("id");
            sheet.content.addView(activity.popupUi.actionLink(room.optString("name"), projectHint(room), () -> {
                sheet.dismiss();
                if (dialog != null && !id.equals(selectedCourtId) && requestId.isEmpty()) selectCourt(id);
            }));
        }
        sheet.show();
    }

    private String projectHint(JSONObject room) {
        String id = room.optString("id");
        return "项目 " + id.substring(0, Math.min(id.length(), 8));
    }

    private void request(String op, JSONObject payload) {
        action = op;
        if (op.equals("collab.list")) dirty = false;
        requestId = UUID.randomUUID().toString();
        activity.js("researchRequest(" + JSONObject.quote(op) + "," + payload + "," + JSONObject.quote(requestId)
                + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
        updateControls();
    }

    private void acknowledgeRoomSnapshot() {
        if (!focusId.isEmpty() || !activity.foreground || dialog == null || !dialog.isShowing() || project == null || !ready || !receivingRequest.isEmpty()) return;
        JSONArray ids = new JSONArray();
        for (JSONObject message : rows(project, "roomMessages")) {
            JSONArray targets = message.optJSONArray("targetDeviceIds");
            if (account.equals(message.optString("authorId")) || message.optLong("receivedAt") > 0
                    || !message.optString("workspaceId").isEmpty() || !message.optString("publicationId").isEmpty()
                    || targets == null || targets.length() > 0 || message.optString("id").isEmpty()) continue;
            ids.put(message.optString("id"));
            if (ids.length() == 120) break;
        }
        if (ids.length() == 0) return;
        try {
            JSONObject payload = new JSONObject().put("projectId", project.getString("id")).put("messageIds", ids);
            receivingRequest = UUID.randomUUID().toString();
            receivingFullBatch = ids.length() == 120;
            activity.js("researchRequest('collab.room.received'," + payload + "," + JSONObject.quote(receivingRequest)
                    + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
        } catch (JSONException e) { throw new IllegalStateException(e); }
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
        if (!receivingRequest.isEmpty() && receivingRequest.equals(e.optString("requestId"))) {
            receivingRequest = "";
            if (receivingFullBatch && e.optBoolean("ok")) schedule();
            return;
        }
        if (requestId.isEmpty() || !requestId.equals(e.optString("requestId"))) return;
        String op = action;
        requestId = action = "";
        if (!e.optBoolean("ok")) {
            String error = e.optString("error", "请求失败");
            if (op.equals("collab.configureMember") && settingUp) {
                JSONObject member = bindings.optJSONObject(nextBinding - 1);
                bindingErrors.add(channelName(member.optString("deviceId")) + "（" + ChatSurfaceUi.friendlyError(error) + "）");
                configureNext();
                return;
            }
            settingUp = false;
            if (op.equals("collab.room.retry") || op.equals("collab.room.continueCourt") || op.equals("collab.configureCoordinator")) {
                Toast.makeText(activity, "状态待核对，正在刷新 · " + ChatSurfaceUi.friendlyError(error), Toast.LENGTH_LONG).show();
                schedule();
            } else if (op.equals("collab.room.send") && "room_delivery_unknown".equals(error)) {
                showBanner("发送结果待确认，正在自动核对原消息…", false);
                schedule();
            } else {
                if (op.equals("collab.room.send") && !"relay_disconnected".equals(error)) forgetOutbox(false);
                showBanner("请求失败 · " + ChatSurfaceUi.friendlyError(error) + "（可点右上角刷新重试）", true);
            }
            updateControls();
            return;
        }
        JSONObject data = e.optJSONObject("data");
        if (data == null) data = new JSONObject();
        if (op.equals("collab.list")) {
            directory = data;
            if (court) {
                courtRooms = ResearchProjectProvisioner.courtRooms(directory);
                project = ResearchProjectProvisioner.findCourt(courtRooms, selectedCourtId);
                if (project != null && selectedCourtId.isEmpty()) {
                    selectCourt(project.optString("id"));
                    return;
                }
                restoreCourt(project == null ? "" : project.optString("id"));
            } else {
                project = ResearchProjectProvisioner.find(directory, prefs.getString(key + "project", ""));
                if (project != null) prefs.edit().putString(key + "project", project.optString("id")).apply();
            }
            catalog.clear();
            for (JSONObject item : rows(directory, "agentCatalog")) catalog.put(item.optString("id"), item);
            if (!court && settingUp && directory.optBoolean("canManageChannels")) {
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
            acknowledgeRoomSnapshot();
        } else if (op.equals("collab.createProject")) {
            JSONObject created = data.optJSONObject("project");
            if (created != null) prefs.edit().putString(key + "project", created.optString("id")).apply();
            requestRoomList();
        } else if (op.equals("collab.configureMember")) {
            configureNext();
        } else if (op.equals("collab.room.send")) {
            forgetOutbox(true);
            requestRoomList();
        } else if (op.equals("collab.room.continueCourt")) {
            focusRound = 0;
            requestRoomList();
        } else if (op.equals("collab.room.retry") || op.equals("collab.decideApproval") || op.equals("collab.configureCoordinator")) {
            requestRoomList();
        }
        if (dirty && requestId.isEmpty()) schedule();
    }

    private void configureNext() {
        if (nextBinding < bindings.length()) {
            showBanner("正在加入渠道 " + (nextBinding + 1) + " / " + bindings.length() + "…", false);
            request("collab.configureMember", bindings.optJSONObject(nextBinding++));
            return;
        }
        settingUp = false;
        requestRoomList();
    }

    private void forgetOutbox(boolean clearDraft) {
        if(outbox!=null && send!=null) {
            String id=outbox.optString("messageId");
            if (!clearDraft) send.reject(id);
        }
        outbox = null;
        SharedPreferences.Editor edit = prefs.edit().remove(key + "outbox");
        if (clearDraft) {
            restoring = true;
            if (draft != null) draft.setText("");
            restoring = false;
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

    private static String replyAgentId(JSONObject task) {
        for (String field : REPLY_AGENT_IDS) {
            if (task.isNull(field)) continue;
            String id = task.optString(field);
            if (!id.isEmpty()) return id;
        }
        return "";
    }

    private void render() {
        if (composer != null) composer.setTaskRunning(false);
        if (dialog == null || directory == null) return;
        List<String> ids = members();
        targets.retainAll(pickerIds());
        JSONArray routes = new JSONArray();
        try {
            for (String id : ids) routes.put(new JSONObject(catalog.get(id),
                    new String[]{"id", "name", "roomName", "aliases", "runtime", "webSearch", "online"}));
        } catch (JSONException error) { throw new IllegalStateException(error); }
        JSONArray bots = project == null ? null : project.optJSONArray("bots");
        JSONArray defaults = project == null ? null : project.optJSONArray("roomResponderIds");
        recipientCatalog = routes + "," + (bots == null ? "[]" : bots) + "," + (defaults == null ? "undefined" : defaults);
        boolean owner = directory.optBoolean("canManageChannels");
        int missingCount = court || project == null ? 0 : ResearchProjectProvisioner.missingMembers(directory, project).length();
        boolean missing = project == null || missingCount > 0;

        if (!court && owner && missing) {
            setupCard.setVisibility(View.VISIBLE);
            setupHint.setText(project == null
                    ? "创建一个团队共享的资料项目，并把已配置的助手渠道自动加入房间。"
                    : "还有 " + missingCount + " 个可用助手渠道尚未加入本资料室，点击一键补齐。");
            setupBtn.setText(project == null ? "创建资料项目并加入渠道" : "补齐项目渠道（+" + missingCount + "）");
        } else {
            setupCard.setVisibility(View.GONE);
        }
        composer.setVisibility(project == null || !focusId.isEmpty() ? View.GONE : View.VISIBLE);
        drawCourtActions();

        if (project == null && court) {
            transcript.removeAllViews();
            headerSubtitle.setText(courtRooms.isEmpty() ? "暂无项目" : "选择项目");
            headerSubtitle.setOnClickListener(null);
            showBanner("", false);
            if (courtRooms.isEmpty()) {
                addEmptyCard("暂无三省六部项目", "在网页工作台用「三省六部」模板创建聊天室后，点右上角刷新。");
            } else for (JSONObject room : courtRooms) {
                transcript.addView(activity.popupUi.actionLink(room.optString("name"), projectHint(room),
                        () -> selectCourt(room.optString("id"))));
            }
            updateControls();
            return;
        }
        if (project == null) {
            headerSubtitle.setText("尚未创建资料项目");
            transcript.removeAllViews();
            showBanner(owner ? "" : "团队尚未建立资料项目，请联系团队所有者创建。", false);
            addEmptyCard("等待建立资料项目", owner
                    ? "点击上方按钮创建资料项目后，团队成员与多位 AI 助手即可在此共同查资料。"
                    : "资料项目创建完成后，可点击右上角刷新进入。");
            updateControls();
            return;
        }

        String projectName = project.optString("name", "资料聊天室").trim();
        if (court) {
            boolean canSwitch = courtRooms.size() > 1;
            headerSubtitle.setText(projectName + (canSwitch ? " · 切换项目 ▾" : ""));
            headerSubtitle.setOnClickListener(canSwitch ? view -> pickCourt() : null);
        } else {
            headerSubtitle.setText(("资料聊天室".equals(projectName) ? "" : projectName + " · ") + ids.size() + " / " + catalog.size() + " 渠道");
        }

        List<String> notices = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        JSONArray unbound = court ? new JSONArray() : ResearchProjectProvisioner.unboundMembers(directory, project);
        for (int i = 0; i < unbound.length(); i++) {
            JSONObject agent = unbound.optJSONObject(i);
            if (agent != null) blocked.add(channelName(agent.optString("id")));
        }
        if (!blocked.isEmpty()) notices.add("待绑定工作目录：" + TextUtils.join("、", blocked));
        if (!bindingErrors.isEmpty()) notices.add("加入失败：" + TextUtils.join("、", bindingErrors));

        List<JSONObject> messages = rows(project, "roomMessages");
        messages.removeIf(message -> !message.optString("workspaceId").isEmpty() ||
                !focusId.isEmpty() && !focusId.equals(message.optString("id")));
        Set<String> roomMessageIds = new HashSet<>();
        for (JSONObject message : messages) roomMessageIds.add(message.optString("id"));
        if (outbox != null) {
            for (JSONObject item : messages) {
                if (outbox.optString("messageId").equals(item.optString("id"))) { forgetOutbox(true); break; }
            }
            if (outbox != null) notices.add("上次发送待确认，可点击右侧「重试」重新发送原消息");
        }
        if (!notices.isEmpty()) {
            showBanner(TextUtils.join(" · ", notices), !bindingErrors.isEmpty());
        } else {
            showBanner("", false);
        }

        int oldY = scroll.getScrollY();
        boolean atBottom = transcript.getChildCount() == 0 || !scroll.canScrollVertically(1);
        transcript.removeAllViews();

        Map<String, List<JSONObject>> replies = new HashMap<>();
        List<String> replyAgents = new ArrayList<>();
        boolean working = false;
        for (JSONObject task : rows(project, "tasks")) {
            String id = task.optString("roomMessageId");
            if (!id.isEmpty() && roomMessageIds.contains(id)) {
                JSONObject receiver = catalog.get(task.optString("targetDeviceId"));
                if ("running".equals(task.optString("status")) && (receiver == null || receiver.optBoolean("online", true))) working = true;
                replies.computeIfAbsent(id, unused -> new ArrayList<>()).add(task);
                replyAgents.add(replyAgentId(task));
            }
        }
        composer.setTaskRunning(ready && working);
        List<String> memberIds = new ArrayList<>();
        for (JSONObject member : rows(project, "members")) memberIds.add(member.optString("deviceId"));
        for (JSONObject bot : rows(project, "bots")) memberIds.add(bot.optString("id"));
        Map<String, Integer> replySlots = RoomReplySurfaces.assign(memberIds, replyAgents);

        String query = historyFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (!query.isEmpty()) {
            messages.removeIf(m -> {
                if ((m.optString("authorName") + " " + m.optString("text")).toLowerCase(Locale.ROOT).contains(query)) return false;
                for (JSONObject file : rows(m, "attachments")) {
                    if (file.optString("name").toLowerCase(Locale.ROOT).contains(query)) return false;
                }
                List<JSONObject> thread = replies.get(m.optString("id"));
                if (thread != null) for (JSONObject reply : thread) {
                    String value = replyName(reply)
                            + " " + reply.optString("result");
                    if (value.toLowerCase(Locale.ROOT).contains(query)) return false;
                }
                return true;
            });
        }

        if (messages.isEmpty()) {
            addEmptyCard(
                    query.isEmpty() ? (court ? "开始三省六部讨论" : "开始你的第一条资料讨论") : "没有找到匹配的记录",
                    query.isEmpty()
                            ? (court ? "写下任务要求，或输入 @兵部 点名负责验收的 Bot。"
                                    : "直接在下方提问，默认直答助手会自动回复；也可以点「@ 渠道」一次邀请最多 4 位助手。")
                            : "试试换一个关键词，或清空顶部查找框查看全部讨论。");
        } else {
            int start = Math.max(0, messages.size() - visibleCount);
            if (start > 0) {
                Button olderBtn = ChatSurfaceUi.pillButton(activity, colors,
                        "查看更早的讨论（还有 " + start + " 条）", false, false, () -> {
                            visibleCount += 30;
                            render();
                        });
                LinearLayout.LayoutParams olderLp = new LinearLayout.LayoutParams(-2, -2);
                olderLp.gravity = Gravity.CENTER_HORIZONTAL;
                olderLp.topMargin = dp(4);
                olderLp.bottomMargin = dp(10);
                transcript.addView(olderBtn, olderLp);
            }
            for (int i = start; i < messages.size(); i++) {
                addDiscussionCard(messages.get(i), replies.get(messages.get(i).optString("id")), replySlots);
            }
        }

        scroll.post(() -> {
            if (dialog == null) return;
            if (atBottom) scroll.scrollTo(0, Math.max(0, transcript.getHeight() - scroll.getHeight()));
            else scroll.scrollTo(0, oldY);
        });
        updateControls();
    }

    private void addEmptyCard(String heading, String detail) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(28), dp(20), dp(20));

        TextView iconBadge = ChatSurfaceUi.avatarBadge(activity, "#", colors.panelSurface, colors.glow, 48);
        iconBadge.setBackground(ChatSurfaceUi.rounded(activity, colors.panelSurface, colors.rim, DesignTokens.RADIUS_ICON_TILE));
        card.addView(iconBadge, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView title = new TextView(activity);
        title.setText(heading);
        title.setTextSize(16.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(colors.text);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-1, -2);
        tLp.topMargin = dp(12);
        card.addView(title, tLp);

        TextView copy = new TextView(activity);
        copy.setText(detail);
        copy.setTextSize(13.5f);
        copy.setTextColor(colors.muted);
        copy.setGravity(Gravity.CENTER);
        copy.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(6);
        card.addView(copy, cLp);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.topMargin = dp(20);
        transcript.addView(card, cardLp);
    }

    private void addDiscussionCard(JSONObject message, List<JSONObject> thread, Map<String, Integer> replySlots) {
        boolean own = !account.isEmpty() && account.equals(message.optString("authorId"));
        LinearLayout threadView = column();
        LinearLayout card = column();
        send.arrive(message.optString("id"),card);
        card.setBackground(ChatSurfaceUi.rounded(activity, own ? colors.selectedSurface : colors.panelSurface, colors.rim, DesignTokens.RADIUS_PANEL));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        // Author header
        String author = message.optString("authorName", "成员");
        LinearLayout postHead = row();
        TextView avatar = ChatSurfaceUi.avatarBadge(activity, author, colors.selectedSurface, colors.accent, 26);
        postHead.addView(avatar, new LinearLayout.LayoutParams(dp(26), dp(26)));

        TextView authorView = new TextView(activity);
        authorView.setText(author);
        authorView.setTextSize(14);
        authorView.setTypeface(Typeface.DEFAULT_BOLD);
        authorView.setTextColor(colors.text);
        authorView.setSingleLine();
        authorView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp.setMarginStart(dp(8));
        postHead.addView(authorView, aLp);

        String stamp = ChatSurfaceUi.formatTime(message.optLong("createdAt", 0L));
        if (!stamp.isEmpty()) {
            TextView timeView = new TextView(activity);
            timeView.setText(stamp);
            timeView.setTextSize(11);
            timeView.setTextColor(colors.hint);
            postHead.addView(timeView);
        }
        card.addView(postHead, new LinearLayout.LayoutParams(-1, -2));

        // Message body
        String text = message.optString("text");
        if (!text.isEmpty()) {
            TextView postBody = bodyText();
            postBody.setTextColor(colors.text);
            ReplyText.applyLinks(activity, postBody, text, colors.accent);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
            bLp.topMargin = dp(8);
            card.addView(postBody, bLp);
        }

        // Attachment chips
        for (JSONObject file : rows(message, "attachments")) {
            String size = android.text.format.Formatter.formatShortFileSize(activity, file.optLong("size"));
            Button chip = ChatSurfaceUi.pillButton(activity, colors,
                    file.optString("name") + " · " + size + "  ›", false, false, this::openProjectFiles);
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            chip.setCompoundDrawablesRelative(ChatSurfaceUi.icon(activity, UiIcon.Shape.PAPERCLIP, colors.accent, 15), null, null, null);
            chip.setCompoundDrawablePadding(dp(7));
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(-1, -2);
            fLp.topMargin = dp(8);
            card.addView(chip, fLp);
        }

        Set<String> invited = new HashSet<>();
        JSONArray ids = message.optJSONArray("targetDeviceIds");
        if (ids != null) for (int i = 0; i < ids.length(); i++) invited.add(ids.optString(i));
        Map<String, Boolean> answers = new HashMap<>();
        if (thread != null) for (JSONObject task : thread) {
            if (!task.optString("roomParentTaskId", "").isEmpty() || !task.optString("roomReturnForTaskId", "").isEmpty()) continue;
            String agent = replyAgentId(task);
            invited.add(agent);
            answers.put(agent, "completed".equals(task.optString("status")));
        }
        invited.remove("");
        answers.remove("");
        CommandLedger.Run run = court ? CommandLedger.roomRun(project, message, thread, focusRound) : null;
        if (run != null) {
            LinearLayout progress = column();
            progress.setPadding(0, dp(8), 0, 0);
            activity.taskCenter.addProgress(progress, colors, run);
            if (!run.reason.isEmpty()) {
                TextView reason = bodyText();
                reason.setText(run.reason);
                reason.setTextSize(13);
                reason.setMaxLines(3);
                reason.setEllipsize(TextUtils.TruncateAt.END);
                reason.setTextColor(colors.muted);
                progress.addView(reason);
            }
            card.addView(progress);
        } else if (!invited.isEmpty()) {
            TextView receipt = new TextView(activity);
            receipt.setText("已回复 " + Collections.frequency(answers.values(), true) + "/" + invited.size());
            receipt.setTextColor(colors.muted);
            receipt.setTextSize(12);
            receipt.setPadding(0, dp(8), 0, 0);
            card.addView(receipt);
        }
        if (own) {
            long receivedAt = message.optLong("receivedAt");
            MessageReceipt.append(card, "", receivedAt > 0,
                    receivedAt > 0 ? receivedAt : message.optLong("createdAt"), colors.muted,
                    CommandLedger.roomPhase(run == null ? thread : run.steps));
        }

        int inset = dp(36);
        LinearLayout.LayoutParams post = new LinearLayout.LayoutParams(-1, -2);
        post.gravity = own ? Gravity.END : Gravity.START;
        post.setMarginStart(own ? inset : 0);
        post.setMarginEnd(own ? 0 : inset);
        threadView.addView(card, post);

        int newestRound = 1;
        if (thread != null) for (JSONObject task : thread) newestRound = Math.max(newestRound, task.optInt("roomCourtRun", 1));
        if (thread != null) for (JSONObject task : thread) {
            if (focusRound > 0 && task.optInt("roomCourtRun", 1) != focusRound) continue;
            int slot = replySlots.getOrDefault(replyAgentId(task), 0);
            View reply = buildReplyBlock(task, slot);
            LinearLayout.LayoutParams replyLayout = (LinearLayout.LayoutParams) reply.getLayoutParams();
            replyLayout.gravity = Gravity.START;
            replyLayout.setMarginEnd(inset);
            threadView.addView(reply, replyLayout);
            JSONObject options = directory.optJSONObject("replyOptions");
            String option = options == null ? "" : options.optString(task.optString("id"));
            if ("failed".equals(task.optString("status")) && !option.isEmpty()) {
                View link = activity.popupUi.actionLink("只重试这条回复", replyName(task) + " · 可切换成员",
                        () -> retryReply(task, invited, option.equals("confirm")));
                threadView.addView(link);
            }
        }
        if (run != null && run.canDeliver()) addDeliveries(threadView, run);
        if (court && directory.optBoolean("canContinueCourt") && !message.has("publicationId") &&
                (focusRound == 0 || focusRound == newestRound)) {
            JSONObject dispatch = CommandLedger.continuable(thread);
            if (dispatch != null) {
                Button more = ChatSurfaceUi.pillButton(activity, colors, "继续原帖", false, true, () ->
                        continueThread(message.optString("id"), dispatch.optString("id")));
                LinearLayout.LayoutParams next = new LinearLayout.LayoutParams(-2, -2);
                next.topMargin = dp(8);
                threadView.addView(more, next);
            }
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        transcript.addView(threadView, lp);
    }

    private void addDeliveries(LinearLayout threadView, CommandLedger.Run run) {
        ResultExports exports = activity.taskCenter.exports;
        String projectId = run.project.optString("id");
        LinearLayout panel = column();
        panel.setBackground(ChatSurfaceUi.rounded(activity, colors.panelSurface, colors.rim, DesignTokens.RADIUS_PANEL));
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout title = row();
        TextView name = new TextView(activity);
        name.setText("第 " + run.round + " 轮 · 验收通过");
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(colors.text);
        title.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        title.addView(ChatSurfaceUi.pillButton(activity, colors, "导出报告", false, true, () -> exports.report(run, true)));
        panel.addView(title);
        if (run.tests > 0) {
            TextView passed = new TextView(activity);
            passed.setText("测试通过 " + (run.tests - run.failedTests) + "/" + run.tests);
            passed.setTextSize(12);
            passed.setTextColor(colors.muted);
            panel.addView(passed);
        }
        for (JSONObject task : run.outputs) {
            if (!"work".equals(task.optJSONObject("roomManaged").optString("phase")) || !"completed".equals(task.optString("status"))) continue;
            for (JSONObject file : rows(task, "publicationArtifacts")) {
                String filename = file.optString("name");
                String size = android.text.format.Formatter.formatShortFileSize(activity, file.optLong("size"));
                LinearLayout line = row();
                line.setPadding(0, dp(6), 0, 0);
                Button download = ChatSurfaceUi.pillButton(activity, colors, "下载 " + filename + " · " + size, false, false,
                        () -> exports.request(origin, account, projectId, task, file));
                download.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                line.addView(download, new LinearLayout.LayoutParams(0, -2, 1));
                if (ResultExports.isApk(filename) && "apk".equals(file.optString("proofKind"))) {
                    LinearLayout.LayoutParams install = new LinearLayout.LayoutParams(-2, -2);
                    install.setMarginStart(dp(6));
                    line.addView(ChatSurfaceUi.pillButton(activity, colors, "安装 APK", false, true,
                            () -> exports.request(origin, account, projectId, task, file, true)), install);
                }
                panel.addView(line);
            }
            if (!task.optString("worktreePatchHash").isEmpty()) {
                LinearLayout.LayoutParams patch = new LinearLayout.LayoutParams(-1, -2);
                patch.topMargin = dp(6);
                panel.addView(ChatSurfaceUi.pillButton(activity, colors, "下载 Git 补丁", false, false,
                        () -> exports.request(origin, account, projectId, task, null)), patch);
            }
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        threadView.addView(panel, lp);
    }

    private void retryReply(JSONObject task, Set<String> invited, boolean check) {
        if (project == null || pickerSheet != null) return;
        String projectId = project.optString("id");
        DialogUi.Sheet sheet = activity.popupUi.create("原帖重试", replyName(task),
                "其他成员的回复保持不变。选择新成员时，原帖与附件会一同转交。");
        pickerSheet = sheet;
        sheet.dialog.setOnDismissListener(v -> { if (pickerSheet == sheet) pickerSheet = null; });
        android.widget.RadioGroup choices = new android.widget.RadioGroup(activity);
        LinkedHashMap<Integer, String> targets = new LinkedHashMap<>();
        String current = replyAgentId(task);
        LinkedHashMap<String, String> candidates = new LinkedHashMap<>();
        candidates.put(current, replyName(task));
        for (String id : members()) {
            JSONObject agent = catalog.get(id);
            if (agent != null && !invited.contains(id) && agent.optBoolean("online") && (!task.optBoolean("webSearch") || agent.optBoolean("webSearch")))
                candidates.put(id, channelName(id));
        }
        for (JSONObject bot : rows(project, "bots")) {
            String id = bot.optString("id");
            if (candidates.containsKey(bot.optString("routeId")) && !invited.contains(id)) candidates.put(id, bot.optString("name"));
        }
        for (String id : candidates.keySet()) {
            android.widget.RadioButton radio = new android.widget.RadioButton(activity);
            radio.setId(View.generateViewId());
            radio.setText(candidates.get(id) + (current.equals(id) ? " · 原成员" : ""));
            radio.setTextColor(colors.text);
            radio.setMinHeight(dp(44));
            targets.put(radio.getId(), id);
            choices.addView(radio);
            if (current.equals(id)) radio.setChecked(true);
        }
        sheet.content.addView(choices);
        android.widget.CheckBox verified = new android.widget.CheckBox(activity);
        if (check) {
            verified.setText("原请求可能已送达。我已核对原会话，可以重试");
            verified.setTextColor(colors.text);
            sheet.content.addView(verified);
        }
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.setPrimary("确认重试", () -> {
            if (project == null || !projectId.equals(project.optString("id")) || !requestId.isEmpty()) {
                sheet.setError("正在同步，请稍后再试"); return;
            }
            if (check && !verified.isChecked()) { sheet.setError("请先核对原会话，避免重复执行"); return; }
            String selected = targets.get(choices.getCheckedRadioButtonId());
            if (selected == null) return;
            try {
                JSONObject payload = new JSONObject().put("projectId", projectId).put("taskId", task.getString("id"))
                        .put("messageId", task.getString("roomMessageId")).put("expectedAt", task.getLong("updatedAt"))
                        .put("confirmDelivery", verified.isChecked());
                if (!current.equals(selected)) payload.put("targetId", selected).put("confirmSwitch", true);
                sheet.dismiss();
                request("collab.room.retry", payload);
            } catch (JSONException e) { sheet.setError("原帖已更新，请刷新"); }
        });
        sheet.show();
    }

    private String replyName(JSONObject task) {
        if (CommandLedger.systemSummary(task)) return "系统汇总";
        return ResearchProjectProvisioner.replyName(project, task, channelName(task.optString("targetDeviceId")));
    }

    private View buildReplyBlock(JSONObject task, int slot) {
        int fill = RoomReplySurfaces.panel(slot, colors.day, colors.cardSurface);
        int identity = RoomReplySurfaces.identity(slot, colors.day, fill);
        String who = replyName(task);
        String taskStatusCode = task.optString("status");
        boolean failed = "failed".equals(taskStatusCode);
        boolean active = "running".equals(taskStatusCode) || "queued".equals(taskStatusCode);
        boolean done = "completed".equals(taskStatusCode);
        JSONObject approval = task.optJSONObject("approval");
        boolean waitingForTool = "running".equals(taskStatusCode) && approval != null
                && approval.has("decision") && approval.isNull("decision");

        ReplyColors replyColors = new ReplyColors(fill, colors.text, colors.accent, colors.secondaryAccent);
        int statusColor = failed ? colors.error : active ? colors.connecting : done ? colors.online : colors.muted;
        int toneColor = ReplyColors.readable(statusColor, fill);
        int statusFill = ReplyColors.mix(fill, toneColor, .12);
        int statusInk = ReplyColors.readable(statusColor, statusFill);
        int stroke = failed ? colors.errorBorder : Color.TRANSPARENT;

        LinearLayout outer = row();
        outer.setBackground(ChatSurfaceUi.rounded(activity, fill, stroke, DesignTokens.RADIUS_ICON_TILE));
        outer.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams outerLp = new LinearLayout.LayoutParams(-1, -2);
        outerLp.topMargin = dp(10);
        outer.setLayoutParams(outerLp);

        View accentBar = new View(activity);
        accentBar.setBackground(ChatSurfaceUi.rounded(activity, identity, Color.TRANSPARENT, DesignTokens.RADIUS_BAR));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), -1);
        barLp.setMarginEnd(dp(10));
        outer.addView(accentBar, barLp);

        LinearLayout content = column();
        LinearLayout head = row();

        TextView agentBadge = ChatSurfaceUi.avatarBadge(activity, who,
                replyColors.detail, ReplyColors.readable(identity, replyColors.detail), 20);
        head.addView(agentBadge, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView nameView = new TextView(activity);
        nameView.setText(who);
        nameView.setTextSize(13.5f);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        nameView.setTextColor(identity);
        nameView.setMaxLines(court ? 3 : 1);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, -2, 1f);
        nLp.setMarginStart(dp(7));
        nLp.setMarginEnd(dp(6));
        head.addView(nameView, nLp);

        String status = waitingForTool ? "待审批" : taskStatus(taskStatusCode);
        String revisionStage = "";
        if (task.optBoolean("roomCourtRevision")) {
            String stage = task.optString("roomCourtStage");
            if ("draft".equals(stage)) revisionStage = "修订";
            else if ("review".equals(stage)) revisionStage = "复审";
        }
        if (!revisionStage.isEmpty()) status = done ? revisionStage : revisionStage + " · " + status;
        if (!done || !revisionStage.isEmpty()) head.addView(ChatSurfaceUi.statusPill(activity, status,
                statusFill, statusInk, Color.TRANSPARENT));
        content.addView(head, new LinearLayout.LayoutParams(-1, -2));

        JSONObject managed = task.optJSONObject("roomManaged");
        if (managed != null) {
            String label = "第 " + task.optInt("roomCourtRun", 1) + " 轮 · " + CommandLedger.phase(task);
            String state = CommandLedger.activity(task);
            if (!state.isEmpty()) label += " · " + state;
            JSONObject pulse = managed.optJSONObject("activity");
            if (pulse != null && CommandLedger.active(task)) {
                label += "\n最近进展 " + ChatSurfaceUi.formatTime(pulse.optLong("progressAt"))
                        + " · 心跳 " + ChatSurfaceUi.formatTime(pulse.optLong("heartbeatAt"));
                if (managed.has("deadline")) label += " · 截止 " + ChatSurfaceUi.formatTime(managed.optLong("deadline"));
            }
            if (managed.has("stoppedAt")) label += "\n原进程已停止，已保存补丁";
            String verdict = CommandLedger.verdict(task);
            if (!verdict.isEmpty()) label += " · " + verdict;
            JSONObject transfer = task.optJSONObject("handover");
            if (transfer != null) label += "\n故障接管 · " + channelName(transfer.optString("from")) +
                    " → " + channelName(transfer.optString("to")) + " · " + transfer.optString("reason");
            if ("summary".equals(managed.optString("phase")) && managed.optJSONArray("checklist") != null) {
                for (JSONObject item : rows(managed, "checklist")) {
                    String mark = item.optString("status");
                    label += "\n" + ("passed".equals(mark) ? "通过" : "missing".equals(mark) ? "缺失" : "待验") + " · " + item.optString("label");
                }
            }
            String reason = managed.optString("reason");
            if (!reason.isEmpty() && !"passed".equals(managed.optString("verdict"))) label += "\n" + reason;
            TextView stage = bodyText();
            stage.setText(label);
            stage.setTextSize(13);
            stage.setTextColor(ReplyColors.readable(colors.accent, fill));
            content.addView(stage);
        }
        JSONArray attempts = task.optJSONArray("roomRetries");
        if (attempts != null && attempts.length() > 0) {
            TextView retried = bodyText();
            retried.setText("原帖重试 · " + attempts.optJSONObject(attempts.length() - 1).optString("name") + " → " + replyName(task));
            retried.setTextSize(12);
            retried.setTextColor(ReplyColors.readable(colors.muted, fill));
            content.addView(retried);
        }
        String result = CommandLedger.resultText(task);
        if (waitingForTool) {
            addToolApproval(content, task, approval, fill);
        } else if (failed) {
            String error = result.isEmpty() ? task.optString("error") : result;
            TextView failHint = bodyText();
            failHint.setText("回复失败 · " + ChatSurfaceUi.friendlyError(error));
            failHint.setTextSize(13.5f);
            failHint.setTextColor(toneColor);
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
            gap.topMargin = dp(5);
            content.addView(failHint, gap);
        } else if (!result.isEmpty()) {
            TextView replyBody = bodyText();
            replyBody.setTextSize(15);
            new ReplyText(result).apply(activity, replyBody, replyColors);
            replyBody.setTextColor(ReplyColors.readable(colors.text, fill));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
            rLp.topMargin = dp(6);
            content.addView(replyBody, rLp);
        } else if (active && CommandLedger.activity(task).isEmpty()) {
            TextView pendingHint = new TextView(activity);
            pendingHint.setText("queued".equals(taskStatusCode) ? "已进入队列，等待助手响应…" : "正在整理资料并生成回复…");
            pendingHint.setTextSize(13.5f);
            pendingHint.setTextColor(ReplyColors.readable(colors.muted, fill));
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-1, -2);
            pLp.topMargin = dp(5);
            content.addView(pendingHint, pLp);
        }
        if ("collab_room_revision_unavailable".equals(task.optString("roomDispatchIssue"))) {
            TextView issue = bodyText();
            issue.setText("自动修订未启动，原执行节点当前不可用。");
            issue.setTextColor(ReplyColors.readable(colors.error, fill));
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
            gap.topMargin = dp(5);
            content.addView(issue, gap);
        }

        outer.addView(content, new LinearLayout.LayoutParams(0, -2, 1f));
        return outer;
    }

    private void addToolApproval(LinearLayout content, JSONObject task, JSONObject approval, int fill) {
        String summary = approval.optString("summary");
        String approvalId = approval.optString("id");
        boolean canApprove = directory != null && directory.optBoolean("canApproveRoomTools")
                && project != null && !approvalId.isEmpty() && !summary.isEmpty();
        TextView detail = bodyText();
        detail.setText(canApprove ? summary : "等待团队所有者审批工具调用");
        detail.setTextColor(ReplyColors.readable(colors.text, fill));
        LinearLayout.LayoutParams detailLayout = new LinearLayout.LayoutParams(-1, -2);
        detailLayout.topMargin = dp(6);
        content.addView(detail, detailLayout);
        if (!canApprove) return;

        String projectId = project.optString("id");
        String taskId = task.optString("id");
        LinearLayout controls = row();
        Button allow = ChatSurfaceUi.pillButton(activity, colors, "允许一次", true, false,
                () -> decideToolApproval(projectId, taskId, approvalId, "allow"));
        Button deny = ChatSurfaceUi.pillButton(activity, colors, "拒绝", false, false,
                () -> decideToolApproval(projectId, taskId, approvalId, "deny"));
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1);
        first.setMarginEnd(dp(6));
        controls.addView(allow, first);
        controls.addView(deny, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams controlsLayout = new LinearLayout.LayoutParams(-1, -2);
        controlsLayout.topMargin = dp(8);
        content.addView(controls, controlsLayout);
    }

    private void decideToolApproval(String projectId, String taskId, String approvalId, String decision) {
        if (!ready || dialog == null || project == null || !projectId.equals(project.optString("id"))
                || directory == null || !directory.optBoolean("canApproveRoomTools")) return;
        if (!requestId.isEmpty()) {
            activity.notice("正在更新聊天室，请稍后再试");
            return;
        }
        try {
            request("collab.decideApproval", new JSONObject().put("projectId", projectId).put("taskId", taskId)
                    .put("approvalId", approvalId).put("decision", decision));
        } catch (JSONException error) { throw new IllegalStateException(error); }
    }

    private List<String> pickerIds() {
        List<String> ids = members();
        if (!court || project == null) return ids;
        List<String> bots = new ArrayList<>();
        for (JSONObject bot : rows(project, "bots")) {
            if (ids.contains(bot.optString("routeId"))) bots.add(bot.optString("id"));
        }
        return bots;
    }

    private void pickTargets() {
        final Dialog room = dialog;
        final String openedKey = key;
        List<String> ids = pickerIds();
        if (ids.isEmpty()) return;
        if (pickerSheet != null) { pickerSheet.dismiss(); pickerSheet = null; }

        LinkedHashSet<String> picked = new LinkedHashSet<>(targets);
        Map<String, JSONObject> bots = new HashMap<>();
        if (court) for (JSONObject bot : rows(project, "bots")) bots.put(bot.optString("id"), bot);
        DialogUi.Sheet sheet = court
                ? activity.popupUi.create(project.optString("name"), "点名 Bot", "最多选择 4 位。留空时按项目的默认分工处理。")
                : activity.popupUi.create("资料聊天室", "选择回复渠道", "最多选择 4 个渠道；不选则由默认直答助手自动回复。");
        pickerSheet = sheet;
        sheet.dialog.setOnDismissListener(ignored -> { if (pickerSheet == sheet) pickerSheet = null; });

        LinearLayout listBox = column();
        sheet.content.addView(listBox, new LinearLayout.LayoutParams(-1, -2));

        Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            listBox.removeAllViews();
            for (String id : ids) {
                JSONObject bot = bots.get(id);
                JSONObject agent = catalog.get(bot == null ? id : bot.optString("routeId"));
                boolean onlineAgent = agent != null && agent.optBoolean("online");
                boolean webCapable = agent != null && agent.optBoolean("webSearch");
                String detail = (onlineAgent ? "在线" : "离线") + (webCapable ? " · 支持联网搜索" : "");
                boolean selected = picked.contains(id);
                listBox.addView(activity.popupUi.actionCard(bot == null ? channelName(id) : bot.optString("name"), detail, selected, () -> {
                    if (selected) {
                        picked.remove(id);
                    } else if (picked.size() < 4) {
                        picked.add(id);
                    } else {
                        Toast.makeText(activity, "一次最多选择 4 个渠道", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    draw[0].run();
                }));
            }
        };
        draw[0].run();

        sheet.setSecondary("清空选择", () -> {
            picked.clear();
            draw[0].run();
        });
        sheet.setPrimary("确定", () -> {
            sheet.dismiss();
            if (room != dialog || !room.isShowing() || !openedKey.equals(key)) return;
            targets.clear();
            targets.addAll(picked);
            prefs.edit().putStringSet(key + "targets", new LinkedHashSet<>(targets)).apply();
            updateControls();
        });
        sheet.show();
    }

    private void openProjectFiles() {
        if (project == null) return;
        android.net.Uri link = android.net.Uri.parse(origin).buildUpon().path("/workspace")
                .appendQueryParameter("project", project.optString("id")).build();
        try { activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, link)); }
        catch (android.content.ActivityNotFoundException e) { showBanner("请安装浏览器以打开项目附件。", true); }
    }

    private void refreshRecipientPreview() {
        if (activity.engine == null || recipientCatalog.isEmpty()) return;
        String text = draft.getText().toString();
        // Only messages containing a possible mention need parsing as the user types.
        boolean hasMention = text.indexOf('@') >= 0;
        int caret = hasMention && draft.getSelectionStart() == draft.getSelectionEnd() ? draft.getSelectionStart() : -1;
        String args = JSONObject.quote(hasMention ? text : "") + "," + new JSONArray(targets) + "," + recipientCatalog
                + (court ? "," + caret : "");
        if (args.equals(previewRequest)) return;
        previewRequest = args;
        preview = null;
        mentionStrip.setVisibility(View.GONE);
        Dialog room = dialog;
        activity.engine.evaluateJavascript("researchRecipients(" + args + ")", value -> {
            if (dialog != room || !args.equals(previewRequest)) return;
            try { preview = new JSONObject(value == null ? "" : value); }
            catch (JSONException ignored) {
                // The relay still resolves mentions on send when a WebView cannot preview them.
                preview = new JSONObject(Collections.singletonMap("unavailable", true));
            }
            if (court) drawMentionChoices();
            updateControls();
        });
    }

    private void drawMentionChoices() {
        mentionChoices.removeAllViews();
        JSONObject completion = preview.optJSONObject("completion");
        if (completion == null) return;
        int start = completion.optInt("start"), end = completion.optInt("end");
        final String query = previewRequest;
        for (JSONObject bot : rows(completion, "choices")) {
            String name = bot.optString("name") + (bot.optBoolean("online") ? "" : " · 离线");
            Button choice = ChatSurfaceUi.pillButton(activity, colors, name, false, false, () -> {
                if (!query.equals(previewRequest) || draft.getSelectionEnd() != end || !draft.isEnabled()) return;
                String insertion = bot.optString("mention") + " ";
                draft.getText().replace(start, end, insertion);
                draft.setSelection(Math.min(start + insertion.length(), draft.length()));
                draft.requestFocus();
            });
            choice.setContentDescription("点名 " + name);
            mentionChoices.addView(choice);
        }
        mentionStrip.scrollTo(0, 0);
    }

    private void updateControls() {
        if (dialog == null || send == null) return;
        boolean locked = outbox != null, writing = requestId.length() > 0 && !action.equals("collab.list");
        draft.setEnabled(!locked && !writing);

        boolean canPick = !locked && !writing && !pickerIds().isEmpty();
        recipients.setEnabled(canPick);
        boolean hasTargets = !targets.isEmpty();
        recipients.setText((court ? "@ 点名" : "@ 渠道") + (hasTargets ? " (" + targets.size() + ")" : "") + " ▾");
        ChatSurfaceUi.stylePillButton(activity, recipients, colors, false, hasTargets, canPick);

        refreshRecipientPreview();
        mentionStrip.setVisibility(canPick && court && preview != null && preview.optJSONObject("completion") != null ? View.VISIBLE : View.GONE);
        boolean capable = preview != null && preview.optBoolean("searchable");
        String problem = preview == null ? "" : preview.optString("error");
        List<String> names = new ArrayList<>();
        JSONArray recipientsList = preview == null ? null : preview.optJSONArray("names");
        if (recipientsList != null) for (int i = 0; i < recipientsList.length(); i++) names.add(recipientsList.optString(i));
        String searchHint = capable ? "" : preview != null && preview.optBoolean("explicit")
                ? "部分成员不支持联网，可更换渠道" : "联网需指定支持搜索的成员";
        String summary = preview == null ? "读取接收者中…" : preview.optBoolean("unavailable") ? "接收者以中继解析为准"
                : names.isEmpty() ? "仅发布到聊天室" : (preview.optBoolean("explicit") ? "发给 " : "默认发给 ") + TextUtils.join("、", names);
        if (managed() && preview != null && !preview.optBoolean("explicit") && !hasTargets) {
            summary = directory.optBoolean("canContinueCourt") ? "总指挥托管 · 自动派工与验收" : "仅聊天 · 管理员可派工";
            searchHint = "";
        }
        if (preview != null && preview.optBoolean("api")) summary += "\n本条消息和近期讨论将发给所选模型 API。";
        if (!searchHint.isEmpty() && preview != null) summary += "\n" + searchHint;
        targetSummary.setText(problem.isEmpty() ? summary : problem);
        targetSummary.setTextColor(problem.isEmpty() ? colors.muted : colors.error);
        boolean activeSearch = capable && searchOn;
        boolean searchEnabled = canPick;
        webSearchBtn.setEnabled(searchEnabled);
        webSearchBtn.setText(activeSearch ? "联网已开" : "联网搜索");
        webSearchBtn.setContentDescription(capable ? webSearchBtn.getText() : searchHint + "，选择渠道");
        ChatSurfaceUi.stylePillButton(activity, webSearchBtn, colors, false, activeSearch, searchEnabled);
        webSearchBtn.setCompoundDrawablesRelative(
                ChatSurfaceUi.icon(activity, UiIcon.Shape.GLOBE,
                        !searchEnabled ? colors.hint : activeSearch ? colors.accent : colors.muted, 15),
                null, null, null);

        boolean canSend = project != null && ready && requestId.isEmpty() && (locked || preview != null && problem.isEmpty())
                && !draft.getText().toString().trim().isEmpty();
        send.setEnabled(canSend);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) send.getLayoutParams();
        int desiredWidth = locked ? -2 : dp(44);
        if (lp != null && lp.width != desiredWidth) {
            lp.width = desiredWidth;
            send.setLayoutParams(lp);
        }
        ChatSurfaceUi.styleSendButton(activity, send, colors, canSend, locked);
    }

    private void submit() {
        if (!requestId.isEmpty() || project == null) return;
        if (outbox == null) {
            String text = draft.getText().toString();
            if (text.trim().isEmpty()) return;
            try {
                JSONArray resolved = court && preview != null ? preview.optJSONArray("targetIds") : null;
                outbox = new JSONObject().put("projectId", project.getString("id")).put("messageId", UUID.randomUUID().toString())
                        .put("text", text).put("targetDeviceIds", resolved == null ? new JSONArray(targets) : resolved);
                if (preview != null && preview.optBoolean("searchable") && searchOn) outbox.put("webSearch", true);
            } catch (JSONException e) { throw new IllegalStateException(e); }
            prefs.edit().putString(key + "outbox", outbox.toString()).apply();
        }
        if (project.optString("id").equals(outbox.optString("projectId"))) {
            request("collab.room.send", outbox);
            send.begin(outbox.optString("messageId"),draft,draft.getText().toString());
        }
        else { forgetOutbox(false); showBanner("项目已变更，请重新选择渠道并发送。", true); updateControls(); }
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
        if (items != null) for (int i = 0; i < items.length(); i++) {
            if (items.optJSONObject(i) != null) result.add(items.optJSONObject(i));
        }
        return result;
    }

    private TextView bodyText() {
        TextView view = new TextView(activity);
        view.setTextSize(15.5f);
        view.setLineSpacing(dp(4), 1.05f);
        view.setTextIsSelectable(true);
        view.setHighlightColor(colors.highlight);
        return view;
    }

    private LinearLayout column() { LinearLayout l = new LinearLayout(activity); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(activity); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private int dp(int n) { return activity.dp(n); }
}
