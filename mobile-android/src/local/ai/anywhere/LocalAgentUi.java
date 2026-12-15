package local.ai.anywhere;

import android.app.Dialog;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.graphics.BitmapFactory;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A phone-owned conversation that runs its own local tools and configured model. */
final class LocalAgentUi {
    private static final String KNOWLEDGE_MARKER = "【当前对话主动选用的本机技能与知识】\n";
    private static final String MEMORY_MARKER = "【当前对话主动选用的本机记忆与资料】\n";
    private static final int PICK_IMAGE = 0x2731, PICK_ATTACHMENT = 0x2733;
    private final MainActivity activity;
    private final SharedPreferences store;
    private final LocalAgentCredentials credentials;
    private final LocalAgentModelProfilesUi modelProfiles;
    private final LocalAgentUsageLedger usageLedger;
    private final LocalAgentUsageUi usageUi;
    private final LocalAgentSkillsUi skills;
    private final LocalAgentMemoryUi memory;
    private final LocalAgentAppsUi appsUi;
    private final LocalAgentNetworkUi networkUi;
    private final LocalAgentReadinessUi readinessUi;
    private final LocalAgentFileShareUi fileShareUi;
    private LocalAgentTextPreviewUi textPreview;
    private final LocalAgentTools tools;
    private final LocalAgentCheckpoint checkpoints;
    private final LocalAgentQueue queue;
    private final LocalAgentQueueUi queueUi;
    private final LocalAgentTaskCenter center;
    private DialogUi.Sheet taskCenterSheet;
    private DialogUi.Sheet readingTaskQuestion;
    private LocalAgentCheckpoint.Snapshot recovery;
    private boolean recoveryReadFailed;
    private LocalAgentPdfUi pdf;
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();
    private Dialog dialog;
    private AppPalette palette;
    private LinearLayout rows;
    private BorderBeamCard composer;
    private ConversationScroll scroll;
    private EditText input;
    private TextView status, conversationHeading;
    private LinearLayout recoveryPanel;
    private TextView recoveryText;
    private Button continueTask, copyTask, abandonTask;
    private Button stop, modelButton, attachButton, removeAttachment;
    private SendFlightButton send;
    private JSONObject flightRow;
    private LinearLayout attachmentRow;
    private ImageView imagePreview;
    private TextView attachmentName, attachmentLabel;
    private LocalAgentAttachment selectedAttachment;
    private AttachmentRead attachmentRead;
    // Only presentation data lives in the chat. Actual sends still resolve the current credentials.
    private boolean computerVision, modelReady;
    private String textRecipient, visionRecipient;
    private long labelRevision;
    private String attachmentPickerSession;
    private JSONObject session;
    private String sessionId = "";
    private String deletingSession = "";
    private JSONArray history = new JSONArray(), transcript = new JSONArray();
    private final Set<String> selectedSkills = new LinkedHashSet<>();
    private final Set<String> selectedMemory = new LinkedHashSet<>();
    private LocalAgentRunner.Call call;
    private Thread sampling;
    private boolean running;
    private long runId, draftRevision;

    LocalAgentUi(MainActivity activity) {
        this.activity = activity;
        store = activity.getSharedPreferences("local_agent_chats", 0);
        credentials = new LocalAgentCredentials(activity);
        usageLedger = new LocalAgentUsageLedger(activity.getNoBackupFilesDir());
        usageUi = new LocalAgentUsageUi(activity, usageLedger);
        modelProfiles = new LocalAgentModelProfilesUi(activity, state -> {
            if (status != null && !running) status.setVisibility(View.GONE);
            if (dialog != null) updateModelLabel(state);
        }, this::sheet, usageUi::open);
        skills = new LocalAgentSkillsUi(activity);
        memory = new LocalAgentMemoryUi(activity);
        appsUi = new LocalAgentAppsUi(activity);
        networkUi = new LocalAgentNetworkUi(activity);
        readinessUi = new LocalAgentReadinessUi(activity);
        fileShareUi = new LocalAgentFileShareUi(activity);
        tools = new LocalAgentTools(activity);
        checkpoints = new LocalAgentCheckpoint(activity);
        queue = new LocalAgentQueue(activity);
        center = new LocalAgentTaskCenter(checkpoints, queue);
        queueUi = new LocalAgentQueueUi(activity, queue, new LocalAgentQueueUi.Host() {
            public String sessionId(){return sessionId;}
            public Object chatIdentity(){return dialog;}
            public boolean visible(){return dialog!=null && dialog.isShowing() && activity.foreground && !sessionId.equals(deletingSession);}
            public boolean running(){return running;}
            public boolean blocked(){return sessionId.equals(deletingSession) || recovery!=null || recoveryReadFailed || center.isRunning(sessionId);}
            public boolean hasAttachment(){return selectedAttachment!=null || attachmentRead!=null;}
            public String draft(){return input==null?"":input.getText().toString();}
            public long draftRevision(){return draftRevision;}
            public void clearDraft(long revision){if(input!=null && draftRevision==revision)input.setText("");}
            public List<String> skills(){return new ArrayList<>(selectedSkills);}
            public List<String> memories(){return new ArrayList<>(selectedMemory);}
            public Set<String> receipts(String id){return queueReceipts(object(store.getString("chat:"+id,"{}")));}
            public boolean localText(String text){
                if(LocalAgentReadinessUi.matches(text))return true;
                if(PhonePerformanceQuery.explicit(text)!=null)return true;
                if(PhonePerformanceQuery.natural(text)!=null){try{return credentials.load()==null;}catch(Exception unavailable){return false;}}
                return LocalAgentAppQuery.keyword(text) != null || LocalAgentAppStatus.packageArgument(text) != null || LocalAgentUsageLedger.chatRange(text) != null || nativeKind(text) != null;
            }
            public LocalAgentRunner.Config config()throws Exception{return credentials.load();}
            public boolean startClaim(LocalAgentQueue.Claim claim){return startMessage(claim.item.text,null,claim,false);}
            public void notice(String text,boolean error){banner(text,error);}
            public void changed(){updateControls();}
        });
    }

    void open() {
        if (dialog != null && dialog.isShowing()) return;
        load(store.getString("selected", ""));
        showChat();
    }

    void openLinux() {openLinuxCommand("");}
    void openLinuxCommand(String command) {open(); if(dialog!=null && !sessionId.isEmpty())activity.workspaces.linux.open("local:"+sessionId,command);}
    void openWithDraft(String text) {openResearchDraft(text,null);}
    void openFollowupDraft(String text,Runnable accepted) { openDraft(text,null,accepted); }
    void openResearchDraft(String text, LocalAgentAttachment attachment) {openDraft(text,attachment,null);}
    private void openDraft(String text, LocalAgentAttachment attachment, Runnable accepted) {
        if (text == null || text.trim().isEmpty()) { open(); return; }
        Runnable accept = () -> {
            stopRun(false); save(); dismissChat(); load("");
            put(session, "draft", text); save(); showChat();
            if(attachment!=null)showAttachment(attachment);
            if(accepted!=null)accepted.run();
        };
        if (!running) { accept.run(); return; }
        DialogUi.Sheet confirm = sheet("手机 Agent", "打开分享内容？", "当前任务仍在执行。停止后会新建本机对话；原对话和草稿会保留，分享内容不会自动发送。");
        confirm.setPrimary("停止并打开", () -> { confirm.dismiss(); accept.run(); });
        confirm.setSecondary("取消", confirm::dismiss); confirm.show();
    }

    /** The sender already submitted this command; preserve their chat and run in a separate local chat. */
    void submitPhoneTask(String command) {
        String goal = LocalAgentPhoneTask.goal(command);
        if (goal == null) return;
        open();
        if (taskCenterGoal(goal)) { openTaskCenter(); return; }
        if (selectedAttachment != null || attachmentRead != null) {
            banner("当前本机对话还有附件草稿。请先发送或移除附件，再从原对话重试手机任务；原目标和附件都已保留。", false);
            return;
        }
        Runnable execute = () -> {
            stopRun(false);
            if (!save(true)) { banner("原对话未能保存，没有开始新任务。请重试。", true); return; }
            dismissChat(); load(""); put(session, "draft", command); save(); showChat();
            send(false);
        };
        if (!running && !center.isRunning(sessionId)) { execute.run(); return; }
        DialogUi.Sheet confirm = sheet("手机任务", "当前手机任务仍在运行", "新目标保留在原对话。停止当前任务后，会新建本机对话执行这个目标；原记录与文字草稿保留。");
        Dialog owner = dialog; String id = sessionId;
        confirm.setPrimary("停止并执行新任务", () -> {
            if (dialog != owner || !id.equals(sessionId) || !activity.foreground) return;
            confirm.dismiss(); execute.run();
        });
        confirm.setSecondary("保留当前任务", confirm::dismiss); confirm.show();
    }

    static boolean taskCenterGoal(String goal) {
        return goal != null && (goal.isEmpty() || goal.equals("任务") || goal.equals("任务中心"));
    }

    static String taskText(String text) {
        String goal = LocalAgentPhoneTask.goal(text);
        return goal == null ? text : goal;
    }

    private void showChat() {
        modelReady = false;
        computerVision = false;
        textRecipient = visionRecipient = "";
        palette = AppPalette.read(activity);
        ChatSurfaceUi.Screen screen = ChatSurfaceUi.createFullscreen(activity, palette);
        dialog = screen.dialog;
        LinearLayout panel = screen.root;
        panel.setGravity(Gravity.BOTTOM);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(ChatSurfaceUi.headerIconButton(activity, palette, UiIcon.Shape.BACK, "关闭手机 Agent", false, this::close), new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout identity = new LinearLayout(activity);
        identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPaddingRelative(dp(8), 0, dp(4), 0);
        conversationHeading = text(session.optString("title", "新对话"), 16, palette.text);
        conversationHeading.setTypeface(Typeface.DEFAULT_BOLD);
        conversationHeading.setSingleLine();
        conversationHeading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        identity.addView(conversationHeading);
        identity.addView(text("手机 Agent · 本机", 12, palette.muted));
        identity.setOnClickListener(view -> openChatOptions());
        identity.setFocusable(true);
        identity.setContentDescription("手机 Agent 对话选项");
        if (android.os.Build.VERSION.SDK_INT >= 26) identity.setTooltipText("对话选项");
        header.addView(identity, new LinearLayout.LayoutParams(0, -2, 1f));
        modelButton = pill("选用模型", () -> {
            if (running) { banner("请先停止当前任务，再切换模型。", false); return; }
            modelProfiles.open();
        });
        modelButton.setSingleLine();
        modelButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modelButton.setMaxWidth(Math.min(dp(196), activity.getResources().getDisplayMetrics().widthPixels / 2));
        header.addView(modelButton);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(-1, -2); headerLp.bottomMargin = dp(8);
        panel.addView(header, headerLp);

        status = text("", 12, palette.muted);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2); statusLp.bottomMargin = dp(4);
        panel.addView(status, statusLp);
        recoveryPanel = new LinearLayout(activity); recoveryPanel.setOrientation(LinearLayout.VERTICAL);
        recoveryText = text("", 13, palette.muted); recoveryText.setPadding(dp(8), dp(4), dp(8), dp(4));
        recoveryPanel.addView(recoveryText);
        LinearLayout recoveryActions = new LinearLayout(activity);
        continueTask = pill("继续任务", this::continueTask);
        copyTask = pill("复制原问题", this::copyTask);
        abandonTask = pill("放弃任务", this::abandonTask);
        for (Button button : new Button[]{continueTask, copyTask, abandonTask}) recoveryActions.addView(button, new LinearLayout.LayoutParams(0, -2, 1f));
        recoveryPanel.addView(recoveryActions); panel.addView(recoveryPanel);

        scroll = new ConversationScroll();
        rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0, 0, 0, dp(8));
        scroll.addView(rows, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        // A floating jump button can obscure the very message the user scrolled up to read.
        LinearLayout.LayoutParams jump = new LinearLayout.LayoutParams(-2, -2);
        jump.setMarginEnd(dp(6));
        header.addView(scroll.latest, header.indexOfChild(modelButton), jump);
        stop = pill("停止当前任务", () -> stopRun(true));
        panel.addView(stop);
        attachmentRow = new LinearLayout(activity); attachmentRow.setGravity(Gravity.CENTER_VERTICAL);
        imagePreview = new ImageView(activity); imagePreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imagePreview.setContentDescription("本次选中的图片预览");
        attachmentRow.addView(imagePreview, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout file = new LinearLayout(activity);
        file.setOrientation(LinearLayout.VERTICAL);
        file.setPaddingRelative(dp(6), 0, dp(6), 0);
        attachmentName = text("", 13, palette.text);
        attachmentName.setSingleLine();
        attachmentName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        file.addView(attachmentName);
        attachmentLabel = text("", 12, palette.muted);
        attachmentLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        file.addView(attachmentLabel);
        attachmentRow.addView(file, new LinearLayout.LayoutParams(0, -2, 1f));
        removeAttachment = pill("移除附件", () -> { draftRevision++; clearAttachment(); });
        attachmentRow.addView(removeAttachment);
        LinearLayout.LayoutParams attLp = new LinearLayout.LayoutParams(-1, -2); attLp.bottomMargin = dp(4);
        panel.addView(attachmentRow, attLp);
        attachmentRow.setVisibility(View.GONE);
        composer = new BorderBeamCard(activity);
        composer.setGravity(Gravity.BOTTOM);
        composer.setBaselineAligned(false);
        composer.setPadding(dp(5), dp(6), dp(6), dp(6));
        ChatSurfaceUi.styleComposerCard(activity, composer, palette, false);
        attachButton = ChatSurfaceUi.headerIconButton(activity, palette, UiIcon.Shape.PLUS,
                "添加图片或文件", false, () -> pickAttachment(false));
        composer.addView(attachButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        input = new EditText(activity);
        input.setTextColor(palette.text); input.setHintTextColor(palette.muted); input.setTextSize(16);
        input.setHint("输入消息…");
        input.setBackground(null);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setMinHeight(dp(44));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64000)});
        input.setPaddingRelative(dp(9), dp(6), dp(6), dp(6));
        ChatSurfaceUi.styleCursor(activity, input, palette);
        input.setText(session.optString("draft"));
        input.setSelection(input.length());
        input.setMaxLines(input.length() == 0 ? 1 : 5);
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        Button voiceBtn = ChatSurfaceUi.headerIconButton(activity, palette, UiIcon.Shape.MICROPHONE,
                "语音输入", false, this::voice);
        LinearLayout.LayoutParams voiceLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        voiceLp.setMarginEnd(dp(6));
        composer.addView(voiceBtn, voiceLp);
        send = ChatSurfaceUi.createSendButton(activity, palette, this::send);
        send.setEnabled(false);
        send.setContentDescription("发送给手机 Agent");
        composer.addView(send, new LinearLayout.LayoutParams(dp(44), dp(44)));
        panel.addView(composer);
        EditText editor = input;
        panel.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (editor != input) return;
            if (right - left != oldRight - oldLeft) {
                modelButton.setMaxWidth(Math.min(dp(196), panel.getWidth() / 2));
                scroll.styleLatest();
            }
            fitDraftLines(editor, panel, header);
        });
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                fitDraftLines(editor, panel, header);
                draftRevision++;
                // Keep the draft recoverable without serializing the transcript on every keystroke.
                String draft = s.toString();
                put(session, "draft", draft);
                store.edit().putString("draft:" + sessionId, draft).apply();
                updateControls();
            }
            public void afterTextChanged(Editable value) {}
        });
        input.setOnFocusChangeListener((view, focused) -> ChatSurfaceUi.styleComposerCard(activity, composer, palette, focused));
        dialog.setOnDismissListener(ignored -> {
            stopRun(false);
            clearAttachment(); save();
            closeSheets();
            dialog = null; input = null; rows = null; scroll = null; status = null;
        });
        render();
        updateModelLabel(null);
        dialog.show();
        panel.requestFocus();
        queueUi.refresh();
    }

    private void fitDraftLines(EditText editor, LinearLayout panel, View header) {
        if (editor != input || panel.getHeight() == 0) return;
        boolean withFile = attachmentRow.getVisibility() == View.VISIBLE;
        boolean tight = editor.hasFocus() && panel.getHeight() < dp(withFile ? 232 : 188);
        boolean inline = tight && withFile && panel.getHeight() < dp(150) && panel.getWidth() >= dp(460);
        if (inline != (attachmentRow.getParent() == composer)) placeAttachment(panel, inline);
        // Only the conversation is flexible. Reserve the measured rows before growing the editor.
        int room = panel.getHeight();
        for (int i = 0; i < panel.getChildCount(); i++) {
            View row = panel.getChildAt(i);
            if (row == header || row == composer) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
            if (row.getVisibility() != View.GONE && lp.weight == 0)
                room -= row.getHeight() + lp.topMargin + lp.bottomMargin;
        }
        header.setVisibility(tight ? View.GONE : View.VISIBLE);
        // Only trim the frame for attachments. Preserve normal draft sizing and the 44 dp buttons.
        boolean compactFile = tight && withFile;
        rows.setPadding(0, 0, 0, compactFile ? 0 : dp(8));
        int inset = dp(compactFile ? 3 : 6);
        composer.setPadding(dp(5), inset, dp(6), inset);
        int details = compactFile ? 1 : Integer.MAX_VALUE;
        if (attachmentLabel.getMaxLines() != details) attachmentLabel.setMaxLines(details);
        panel.setPadding(panel.getPaddingLeft(), dp(compactFile ? 2 : (palette.compact ? 4 : 6)),
                panel.getPaddingRight(), dp(compactFile ? 2 : (palette.compact ? 6 : 10)));
        room -= panel.getPaddingTop() + panel.getPaddingBottom();
        if (header.getVisibility() == View.VISIBLE) room -= header.getHeight() + dp(8);
        // Leave space for a message above the composer, even when the draft itself scrolls.
        int available = room - dp(48) - 2 * inset - editor.getPaddingTop() - editor.getPaddingBottom();
        int lines = editor.length() == 0 ? 1 : Math.max(1, Math.min(5, available / editor.getLineHeight()));
        if (editor.getMaxLines() != lines) editor.setMaxLines(lines);
    }

    // With a tall landscape keyboard there may be only 110 dp for both reading and typing.
    // Move the same preview and remove control rather than duplicating the attachment or shrinking the editor.
    private void placeAttachment(LinearLayout panel, boolean inline) {
        ((LinearLayout) attachmentRow.getParent()).removeView(attachmentRow);
        if (inline) {
            LinearLayout.LayoutParams preview = new LinearLayout.LayoutParams(0, dp(44), .68f);
            preview.gravity = Gravity.CENTER_VERTICAL;
            composer.addView(attachmentRow, 1, preview);
        } else {
            LinearLayout.LayoutParams preview = new LinearLayout.LayoutParams(-1, -2);
            preview.bottomMargin = dp(4);
            panel.addView(attachmentRow, panel.indexOfChild(composer), preview);
        }
        updateRemoveLabel();
    }

    private void updateRemoveLabel() {
        String label = selectedAttachment != null && !selectedAttachment.images.isEmpty() ? "移除图片" : "移除附件";
        boolean inline = attachmentRow.getParent() == composer;
        removeAttachment.setText(inline ? "移除" : label);
        removeAttachment.setContentDescription(label);
        removeAttachment.setPadding(dp(inline ? 8 : 13), dp(6), dp(inline ? 8 : 13), dp(6));
    }

    private void send() {
        send(true);
    }
    private void send(boolean human) {
        if(input==null)return;
        if (modelProfiles.isSwitching()) { banner("正在切换模型，请稍后发送。", false); return; }
        String original = input.getText().toString();
        if (NativeWorkspaces.matches(original)) {
            if(!human || queueUi.queueing()) {banner("请从当前对话打开本机工具",false);return;}
            if(!canStartPhoneAction())return;
            String id=sessionId; Dialog owner=dialog;
            activity.workspaces.handle(original,"local:"+id,()->dialog==owner && owner.isShowing() && id.equals(sessionId) && !running, result->{
                addQuestion(original); addRow("status", result);
                if(input!=null && original.equals(input.getText().toString()))input.setText("");
                save();render();banner(result,false);
            });return;
        }
        if (PhoneWebSearch.recognizes(original)) {
            if (!human || queueUi.queueing()) { banner("网页搜索只由你在当前输入框亲自发送，不从自动任务或队列打开外部应用。原草稿保留。", false); return; }
            if (!canStartPhoneAction()) return;
            openHumanWebSearch(original);
            return;
        }
        if (PhoneMessageRequest.recognizes(original)) {
            if (!human || queueUi.queueing()) { banner("通信应用发送只能由你在当前输入框亲自按发送，不从自动接续或队列执行。目标仍保留在草稿。", false); return; }
            if (!canStartPhoneAction()) return;
            Dialog owner = dialog; String id = sessionId;
            activity.wechatMessages.fromComposer(original, owner, () -> dialog == owner && owner.isShowing()
                    && id.equals(sessionId) && !id.equals(deletingSession) && !running, result -> {
                addQuestion(original); addRow("status", result.text);
                if (result.status == WechatMessageAccessibilityService.Status.SENT_IN_UI && input != null
                        && original.equals(input.getText().toString())) input.setText("");
                save(); render(); banner(result.text, result.status != WechatMessageAccessibilityService.Status.SENT_IN_UI);
            });
            return;
        }
        String draft = input.getText().toString().trim();
        String goal = LocalAgentPhoneTask.goal(draft);
        String text = taskText(draft);
        if (taskCenterGoal(goal)) { openTaskCenter(); return; }
        if (goal != null && (selectedAttachment != null || attachmentRead != null)) {
            banner("手机任务快捷命令只执行文字目标。请先发送或移除当前附件，草稿与附件已保留。", false); return;
        }
        if (goal != null && queueUi.queueing()) { queueUi.enqueueDraft(); return; }
        if (goal != null && draft.regionMatches(true, 0, "/Mika", 0, 5)) {
            String notice = "旧 /Mika 操作命令现由 AI Anywhere 手机 Agent 自己处理，不再连接或委托 Mika。";
            boolean shown = false;
            for (int i = 0; i < transcript.length(); i++) {
                JSONObject previous = transcript.optJSONObject(i);
                if (previous != null && notice.equals(previous.optString("text"))) { shown = true; break; }
            }
            if (!shown) { addRow("status", notice); save(); render(); }
        }
        LocalAgentPhoneTask clock = LocalAgentPhoneTask.clock(text);
        if (clock != null && selectedAttachment == null && attachmentRead == null) {
            try {
                if (goal != null || credentials.load() == null) { previewPhoneClock(clock, draft); return; }
            } catch (Exception unavailable) { banner("模型配置无法读取，尚未执行时钟操作。草稿已保留。", true); return; }
        }
        LocalAgentFileQuery.Request fileRequest = LocalAgentFileQuery.parse(text);
        if (fileRequest != null) {
            try {
                if (goal != null || fileRequest.explicit || LocalAgentFileQuery.local(fileRequest, credentials.load() != null)) { openFileHandoff(fileRequest); return; }
            } catch (Exception unavailable) { banner("模型配置无法读取，尚未选择或交接文件。草稿已保留。", true); return; }
        }
        LocalAgentAppLinkQuery.Request appLink = LocalAgentAppLinkQuery.parse(text);
        if (appLink != null) { openAppLink(appLink); return; }
        String appName = LocalAgentPhoneTask.appName(text);
        if (appName != null && (goal != null || text.startsWith("打开应用"))) { openPhoneApp(appName, draft); return; }
        if(queueUi.queueing()){queueUi.enqueueDraft();return;}
        startMessage(draft,selectedAttachment,null,human);
    }
    static PhoneChatDiagnostics.Kind nativeKind(String text) {
        if (text != null && text.toLowerCase(java.util.Locale.ROOT).contains("shell")) return null;
        if (LocalAgentReadinessUi.matches(text)) return null;
        if (PhonePerformanceQuery.explicit(text) != null || PhonePerformanceQuery.natural(text) != null || PhonePerformanceQuery.avoidsSingleSample(text)) return null;
        PhoneChatDiagnostics.Kind kind = PhoneChatDiagnostics.match(text);
        return kind == PhoneChatDiagnostics.Kind.NETWORK || !ChatDiagnosticSession.matches(text) ? kind : null;
    }
    private boolean startMessage(String draft,LocalAgentAttachment attachment,LocalAgentQueue.Claim claim,boolean human) {
        if(NativeWorkspaces.matches(draft)) {banner("请从当前对话打开本机工具，草稿已保留。",false);return false;}
        if (PhoneWebSearch.recognizes(draft)) {
            banner("网页搜索不从自动任务或队列开始。请在当前输入框亲自发送，原目标保留。", false); return false;
        }
        if (PhoneMessageRequest.recognizes(draft)) {
            banner("通信应用发送不从任务恢复或队列开始，也不会交给模型执行。请在当前输入框亲自发送。", false); return false;
        }
        if (claim != null && LocalAgentPhoneTask.goal(draft) != null) {
            banner("手机任务快捷命令需在当前对话中确认，未从队列自动执行；原目标仍保留。", false); return false;
        }
        LocalAgentFileQuery.Request fileRequest = LocalAgentFileQuery.parse(draft);
        if (fileRequest != null && fileRequest.explicit) {
            if (claim == null) openFileHandoff(fileRequest);
            else banner("文件快捷命令请在当前对话中亲自选择，不从队列自动执行。队列已暂停。", true);
            return false;
        }
        if (running || input == null || sessionId.equals(deletingSession)) return false;
        if (center.isRunning(sessionId)) { banner("这项任务仍在处理或停止收尾，请稍后再发送。", false); return false; }
        if (recovery != null || recoveryReadFailed) { banner("请先继续或放弃上次任务。新草稿会保留。", false); updateControls(); return false; }
        String text = draft.isEmpty() && attachment != null ? "请查看我选择的" + attachment.label() + "。" : taskText(draft);
        if (text.isEmpty() || (claim==null && attachmentRead != null)) return false;
        if (attachment != null && LocalAgentReadinessUi.matches(text)) { banner("手机 Agent 自检只读取本机配置。请先移除附件后发送，草稿和附件已保留。", false); return false; }
        if (attachment != null && PhonePerformanceQuery.explicit(text) != null) { banner("性能复查命令只读取本机状态。请先移除附件后再发送，草稿与附件已保留。", false); return false; }
        boolean mayReadLocally = attachment == null && (claim == null || claim.item.provider.equals("LOCAL"));
        boolean readiness = mayReadLocally && LocalAgentReadinessUi.matches(text);
        String appKeyword = mayReadLocally ? LocalAgentAppQuery.keyword(text) : null;
        String statusPackage = mayReadLocally ? LocalAgentAppStatus.packageArgument(text) : null;
        boolean localApp = appKeyword != null || statusPackage != null;
        LocalAgentUsageLedger.Range usageRange = mayReadLocally ? LocalAgentUsageLedger.chatRange(text) : null;
        LocalAgentCredentials.Snapshot selectedModels = null;
        if (mayReadLocally && claim == null && PhonePerformanceQuery.explicit(text) == null && PhonePerformanceQuery.natural(text) != null) {
            try { selectedModels = credentials.snapshot(); }
            catch (Exception unavailable) { banner("模型凭据无法读取，尚未采样或发送。草稿已保留。", true); return false; }
        }
        final String trendFocus = PhonePerformanceQuery.localFocus(text, selectedModels != null && selectedModels.active() != null,
                attachment != null, claim == null ? null : claim.item.provider);
        PhoneChatDiagnostics.Kind kind = mayReadLocally && usageRange == null && !localApp ? nativeKind(text) : null;
        boolean localRead = readiness || trendFocus != null || kind != null || usageRange != null || localApp;
        if (claim != null && claim.item.provider.equals("LOCAL") && !localRead) {
            banner("这项消息不再是可确定的本机查询，队列已暂停。", true); return false;
        }
        LocalAgentRunner.Config config = null;
        String modelLabel = "";
        if (!localRead) {
            try {
                LocalAgentCredentials.Snapshot models = selectedModels == null ? credentials.snapshot() : selectedModels;
                boolean visual = attachment != null && attachment.usesVision();
                LocalAgentCredentials.Profile profile = visual ? models.vision() : models.active();
                if (visual && profile != null && profile.config.isComputerModel() && attachment.isOriginalPdf()) {
                    if (attachment.pickedPdf != null) readPickedAttachment(attachment.pickedPdf, false);
                    else banner("请点「＋」重新选择 PDF，以页面图片发送给电脑模型。", false);
                    return false;
                }
                if (visual && profile == null) {
                    banner(visionUnavailable(models) + "。草稿和附件已保留。", false);
                    return false;
                }
                if (profile != null) { config = profile.config; modelLabel = profile.name + " · " + profile.config.model; }
            }
            catch (Exception error) { banner("模型凭据无法读取，请重新配置。", true); if(claim==null)openModelSettings(); return false; }
            if (config == null) {
                if (claim == null && activity.localAgentRelay.isConnected()) {
                    banner("请点选一个 AI Anywhere 线上模型即可发送，草稿已保留。", false);
                    modelProfiles.openRelayPicker();
                } else {
                    banner("这条消息需要模型。可选用 AI Anywhere 线上模型或手动配置，草稿已保留。", false);
                    if (claim == null) openModelSettings();
                }
                return false;
            }
            if(claim!=null && !claim.item.matches(config)){banner("模型配置已改变，队列已暂停；没有发送到其他服务。",true);return false;}
        }
        final JSONArray request;
        try {
            request = withoutKnowledge(history);
            Set<String> turnSkills=claim==null?selectedSkills:new LinkedHashSet<>(claim.item.skillIds);
            Set<String> turnMemory=claim==null?selectedMemory:new LinkedHashSet<>(claim.item.memoryIds);
            if (!localRead && !turnSkills.isEmpty()) {
                String context = skills.context(turnSkills);
                if (!context.trim().isEmpty()) request.put(message("system", KNOWLEDGE_MARKER + context));
            }
            if (!localRead && !turnMemory.isEmpty()) {
                String context = memory.context(turnMemory);
                if (!context.trim().isEmpty()) request.put(message("system", MEMORY_MARKER + context));
            }
            JSONObject user = message("user", text);
            if (config != null) user.put("_localHistoryOwner", config.historyOwner());
            if (attachment != null) attachment.attach(user);
            if(claim!=null)claim.attach(user);
            if (localApp) user.put("content", "用户在本机查询了应用。");
            if (kind == PhoneChatDiagnostics.Kind.NETWORK) user.put("content", "用户在本机查看了网络状态。");
            if (trendFocus != null) user.put("content", "用户在本机做了一次性能短时复查。");
            if (readiness) user.put("content", "用户在本机查看了手机 Agent 自检。");
            request.put(user);
        } catch (IllegalArgumentException error) { banner(error.getMessage(), true); return false; }
        catch (Exception error) { banner("无法准备这条消息的资料，草稿与附件已保留。", true); return false; }
        final LocalAgentTaskCenter.Running sampleRun;
        try { sampleRun = localRead ? center.startSampling(sessionId, text) : null; }
        catch (IllegalStateException busy) { banner("这项任务仍在处理，请稍后再发送。", false); return false; }
        LocalAgentRunner.ToolDispatcher turnTools = tools.beginTurn(text, priorTurns(history, config), config, modelLabel,
                human && !localRead && attachment == null);
        running = true;
        long activeRun = ++runId;
        String activeSession = sessionId;
        String question = text + (attachment == null ? "" : "\n【已附加" + attachment.label() + "，附件不保存到聊天记录】");
        if (human && claim == null) addQuestion(question);
        else addRow("user", question);
        flightRow = null;
        if (human && claim==null && send!=null) {
            flightRow=transcript.optJSONObject(transcript.length()-1);
            // The local execution queue has accepted this row. A provider response is a separate receipt.
            put(flightRow, "sentAt", System.currentTimeMillis());
            send.begin(Long.toString(activeRun),input,input.getText().toString());
        }
        if (readiness) put(transcript.optJSONObject(transcript.length() - 1), "agentReadiness", true);
        if ("新对话".equals(session.optString("title"))) {
            put(session, "title", text.substring(0, Math.min(32, text.length())));
            conversationHeading.setText(session.optString("title"));
        }
        if(claim==null){input.setText("");clearAttachment();}
        long submittedRevision = claim==null?draftRevision:-1;
        put(session, "pending", true);
        save(); render(); updateControls();
        if (localRead) banner(readiness ? "正在读取手机 Agent 配置与权限 · 不执行提权或连接验证" : trendFocus != null ? "正在做约 3 秒短时复查… 可随时停止" : appKeyword != null ? "正在查找本机可启动应用…" : "正在读取这部手机的实际状态…", false);
        else if (status != null) status.setVisibility(View.GONE);
        if (localRead) {
            final PhoneChatDiagnostics.Kind sampleKind = kind;
            sampling = new Thread(() -> {
                try {
                    String result;
                    if (readiness) result = LocalAgentReadiness.format(LocalAgentReadiness.read(activity));
                    else if (trendFocus != null) result = PhonePerformanceTrend.collect(activity.getApplicationContext(), trendFocus).text;
                    else if (appKeyword != null) result = LocalAgentAppQuery.answer(activity.getApplicationContext(), appKeyword);
                    else if (statusPackage != null) result = LocalAgentAppStatus.offline(activity.getApplicationContext(), statusPackage);
                    else if (usageRange != null) result = usageLedger.chatReport(usageRange);
                    else result = PhoneChatDiagnostics.collect(activity.getApplicationContext(), sampleKind).text;
                    request.put(message("assistant", readiness ? "已在本机显示手机 Agent 自检结果。" : trendFocus != null ? "已在本机显示这次性能短时复查的结果。" : localApp ? "已在本机显示这次应用查询的结果。"
                            : sampleKind == PhoneChatDiagnostics.Kind.NETWORK ? "已在本机显示这次网络检查的结果。" : result));
                    activity.syncHandler.post(() -> finishResult(activeRun,activeSession,result,request,claim,"",sampleKind == PhoneChatDiagnostics.Kind.NETWORK));
                } catch (InterruptedException stopped) {
                    activity.syncHandler.post(() -> {
                        if (current(activeRun, activeSession)) { failed("短时复查已停止，没有继续采样。", draft, null, submittedRevision, LocalAgentRunner.Code.CANCELLED); queueUi.failed(claim,LocalAgentQueue.Reason.CANCELLED); }
                        else if(claim!=null)queueUi.failed(claim,LocalAgentQueue.Reason.CANCELLED);
                    });
                } catch (Exception error) {
                    activity.syncHandler.post(() -> {
                        if (current(activeRun, activeSession)) { failed("本机采样未完成，请重试。", draft, null, submittedRevision, null); queueUi.failed(claim,LocalAgentQueue.Reason.FAILED); }
                        else if(claim!=null)queueUi.failed(claim,LocalAgentQueue.Reason.CANCELLED);
                    });
                } finally {
                    center.finish(sampleRun);
                    activity.syncHandler.post(() -> refreshAfterStop(activeRun, activeSession));
                }
            }, "local-agent-sample");
            sampling.start();
        } else {
            call = new LocalAgentRunner(config, turnTools, activity.localAgentRelay.transport())
                    .run(request, listener(activeRun, activeSession, draft, attachment, submittedRevision,claim,""), checkpoints, activeSession, text);
        }
        return true;
    }

    private LocalAgentRunner.Listener listener(long activeRun, String activeSession, String draft, LocalAgentAttachment attachment, long submittedRevision,LocalAgentQueue.Claim claim,String receipt) {
        return new LocalAgentRunner.Listener() {
                public void onUsage(LocalAgentRunner.Provider provider, String model, LocalAgentTokenUsage usage) {
                    activity.syncHandler.post(() -> {
                        if (current(activeRun, activeSession) && markLocalReceipt()) save();
                    });
                    try {
                        usageLedger.record(provider, model, usage);
                    } catch (java.io.IOException failedWrite) {
                        activity.syncHandler.post(() -> activity.notice("本次模型用量未能保存。"));
                    }
                }
                public void onStatus(String text) { activity.syncHandler.post(() -> {
                    if (!current(activeRun, activeSession)) return;
                    if (isModelRoundNotice(text)) {
                        if (status != null) status.setVisibility(View.GONE);
                        return;
                    }
                    banner(text, false);
                    JSONObject last = transcript.optJSONObject(transcript.length() - 1);
                    if (last == null || !"event".equals(last.optString("role")) || !text.equals(last.optString("text"))) { addRow("event", text); save(); render(); }
                }); }
                public void onComplete(LocalAgentRunner.Result result) { activity.syncHandler.post(() -> finishResult(activeRun,activeSession,result.text,result.messages,claim,receipt,false)); }
                public void onError(LocalAgentRunner.Failure failure) { activity.syncHandler.post(() -> {
                    if (current(activeRun, activeSession)) { failed(failure.message, draft, attachment, submittedRevision, failure.code); queueUi.failed(claim,failure.code==LocalAgentRunner.Code.CANCELLED?LocalAgentQueue.Reason.CANCELLED:LocalAgentQueue.Reason.FAILED); }
                    else {refreshAfterStop(activeRun, activeSession);if(claim!=null)queueUi.failed(claim,LocalAgentQueue.Reason.CANCELLED);}
                }); }
            };
    }
    private void refreshAfterStop(long activeRun, String activeSession) {
        if (!running && dialog != null && activeSession.equals(sessionId) && (runId == activeRun || runId == activeRun + 1)) {
            refreshRecovery(); updateControls(); queueUi.advance();
        }
    }

    private boolean markLocalReceipt() {
        if (flightRow == null || flightRow.has("receivedAt")) return false;
        put(flightRow, "receivedAt", System.currentTimeMillis());
        LinearLayout bubble = rows.findViewWithTag(flightRow);
        if (bubble != null) {
            bubble.removeViewAt(1);
            appendReceipt(bubble, flightRow);
        }
        return true;
    }
    private boolean current(long activeRun, String activeSession) { return running && activeRun == runId && activeSession.equals(sessionId) && dialog != null; }
    private void finishResult(long activeRun,String activeSession,String answer,JSONArray messages,LocalAgentQueue.Claim claim,String receipt,boolean network) {
        if(current(activeRun,activeSession)){
            markLocalReceipt();
            completed(answer,messages,claim,receipt,network);return;
        }
        if(claim==null && receipt.isEmpty()){refreshAfterStop(activeRun,activeSession);return;}
        // A genuine final result may arrive after closing the chat. Save only its original chat,
        // keeping the currently selected chat and its latest draft untouched.
        JSONObject original = storedChat(activeSession);
        if(!activeSession.equals(original.optString("id"))){if(claim!=null)queueUi.failed(claim,LocalAgentQueue.Reason.CANCELLED);return;}
        JSONArray updated = storedHistory(messages);
        JSONArray previous=original.optJSONArray("history"), log=original.optJSONArray("transcript");
        if(previous==null)previous=new JSONArray();if(log==null)log=new JSONArray();
        boolean sameOpenLog = activeSession.equals(sessionId) && !running && dialog != null
                && transcript.length() == log.length() && transcript.toString().equals(log.toString());
        JSONObject result = null;
        if (!previous.toString().equals(updated.toString())) {
            result = row("assistant", answer);
            if (network) put(result, "networkCheck", true);
            log.put(result);
        }
        put(original,"history",updated);put(original,"transcript",log);put(original,"pending",false);
        addQueueReceipt(original,claim==null?receipt:claim.receipt);
        boolean recorded = store.edit().putString("chat:" + activeSession, original.toString())
                .remove("draft:" + activeSession).commit();
        if(recorded){
            try{checkpoints.discard(activeSession);}catch(java.io.IOException ignored){/* COMPLETE can be received locally again. */}
            if (activeSession.equals(sessionId) && !running) {
                session = original;
                history = updated;
                if (sameOpenLog) {
                    if (result != null) transcript.put(result);
                    put(session, "transcript", transcript);
                } else {
                    transcript = log;
                    if (result != null && scroll != null) scroll.noteReply();
                }
                refreshRecovery();
                render();
                updateControls();
            }
            queueUi.completed(claim,activeSession);
        }else queueUi.failed(claim,LocalAgentQueue.Reason.FAILED);
    }
    private void completed(String answer, JSONArray messages,LocalAgentQueue.Claim claim,String receipt,boolean network) {
        tools.endTurn();
        running = false; call = null; sampling = null;
        JSONArray updated = storedHistory(messages);
        Set<String> visibleNetwork = currentNetworkReceipts(transcript);
        for (int i = history.length(); i < updated.length(); i++) {
            JSONObject item = updated.optJSONObject(i);
            if (item != null && "tool".equals(item.optString("role")) && !visibleNetwork.contains(item.optString("content")))
                addRow("tool", "工具返回结果\n" + item.optString("content"));
        }
        boolean alreadySaved = history.toString().equals(updated.toString());
        history = updated;
        put(session, "history", history);
        if (!alreadySaved) {
            JSONObject result = row("assistant", answer == null || answer.trim().isEmpty() ? "任务已结束，模型没有返回文字。" : answer);
            if (network) put(result, "networkCheck", true); transcript.put(result);
        }
        addQueueReceipt(session,claim==null?receipt:claim.receipt);
        put(session, "pending", false); boolean recorded = save(true);
        if (recorded) {
            try { checkpoints.discard(sessionId); recovery = null; recoveryReadFailed = false; }
            catch (java.io.IOException error) { refreshRecovery(); }
        } else refreshRecovery();
        render(); updateControls();
        if (recorded) {
            status.setVisibility(View.GONE);
        } else banner("结果已显示，但聊天保存失败。恢复记录已保留。", true);
        if(recorded)queueUi.completed(claim,sessionId);else queueUi.failed(claim,LocalAgentQueue.Reason.FAILED);
    }
    private void failed(String reason, String original, LocalAgentAttachment attachment, long submittedRevision, LocalAgentRunner.Code code) {
        if(send!=null)send.reject(Long.toString(runId));
        tools.endTurn();
        refreshRecovery();
        boolean restore = recovery == null && !recoveryReadFailed && activity.foreground && input != null && draftRevision == submittedRevision
                && input.getText().toString().isEmpty() && selectedAttachment == null && attachmentRead == null;
        running = false; call = null; sampling = null;
        JSONObject error = row("error", reason);
        if (LocalAgentNetworkUi.isNetworkFailure(code)) put(error, "networkCheck", true);
        transcript.put(error); put(session, "pending", false);
        if (restore) { input.setText(original); if (attachment != null) showAttachment(attachment); }
        save(); render(); updateControls(); banner(recovery != null || recoveryReadFailed ? "任务已中断，请检查恢复记录。" : "这次任务没有完成，草稿已保留。", true);
    }
    private void stopRun(boolean explicit) {
        queueUi.pause();
        tools.endTurn();
        if (!running) return;
        if(send!=null)send.reject(Long.toString(runId));
        runId++; running = false;
        if (call != null) call.cancel();
        if (sampling != null) sampling.interrupt();
        call = null; sampling = null;
        refreshRecovery();
        addRow("status", "已停止。停止前已完成的操作不会撤销。");
        put(session, "pending", false); save();
        if (explicit) { render(); updateControls(); banner("已停止", false); }
    }

    private void refreshRecovery() {
        try { recovery = checkpoints.load(sessionId); recoveryReadFailed = false; }
        catch (java.io.IOException error) { recovery = null; recoveryReadFailed = true; }
    }
    private void continueTask() {
        if (running || dialog == null || !activity.foreground || sessionId.equals(deletingSession)) return;
        if (center.isRunning(sessionId)) { banner("这项任务仍在处理或停止收尾，请稍后再检查。", false); return; }
        refreshRecovery(); updateControls();
        if (recovery == null || !recovery.canResume()) return;
        LocalAgentCheckpoint.Snapshot expected=recovery;
        queueUi.recoveryReceipt(expected,receipt -> continueTaskReady(expected.taskId,receipt));
    }
    private void continueTaskReady(String taskId,String queueReceipt) {
        if(running || dialog==null || !activity.foreground || center.isRunning(sessionId) || sessionId.equals(deletingSession))return;
        refreshRecovery();updateControls();
        if(recovery==null || !taskId.equals(recovery.taskId) || !recovery.canResume())return;
        if ("COMPLETE".equals(recovery.stage)) {
            try { completed(recovery.finalText(), recovery.messages(),null,queueReceipt,false); }
            catch (JSONException error) { banner("已完成结果无法读取，请保留恢复记录后重试。", true); }
            return;
        }
        LocalAgentRunner.Config config; String modelLabel;
        try {
            LocalAgentCredentials.Profile profile = credentials.snapshot().active();
            config = profile == null ? null : profile.config;
            modelLabel = profile == null ? "" : profile.name + " · " + profile.config.model;
        }
        catch (Exception error) { banner("模型凭据无法读取，请重新配置。", true); return; }
        if (config == null) { banner("请配置原任务使用的模型后继续。", false); openModelSettings(); return; }
        if (!recovery.matches(config)) { banner("请在模型设置中切回原任务使用的配置，再继续任务。", true); return; }
        LocalAgentRunner.ToolDispatcher turnTools = tools.beginTurn(recovery.userText, priorTurns(history, config), config, modelLabel);
        running = true; long activeRun = ++runId; String activeSession = sessionId;
        put(session, "pending", true); addRow("status", "继续上次任务，使用已保存的实际结果。");
        save(); render(); updateControls(); banner("正在恢复上次任务…", false);
        call = new LocalAgentRunner(config, turnTools, activity.localAgentRelay.transport()).resume(recovery,
                listener(activeRun, activeSession, "", null, -1,null,queueReceipt), checkpoints);
    }
    private void copyTask() {
        if (recovery == null || input == null || running) return;
        if (input.getText().toString().trim().isEmpty() && selectedAttachment == null) { fill(recovery.userText); return; }
        DialogUi.Sheet confirm = sheet("恢复任务", "替换当前草稿？", "原问题只会填入输入框，不会自动发送。当前草稿文字会被替换。");
        String owner = sessionId; String question = recovery.userText;
        confirm.setPrimary("替换草稿", () -> { confirm.dismiss(); if (owner.equals(sessionId) && input != null) fill(question); });
        confirm.setSecondary("保留草稿", confirm::dismiss); confirm.show();
    }
    private void abandonTask() {
        if (running || dialog == null) return;
        if (center.isRunning(sessionId)) { banner("请等待任务停止收尾后再放弃。", false); return; }
        DialogUi.Sheet confirm = sheet("恢复任务", "放弃上次任务？", "会删除这项任务的恢复记录。已经完成的操作不会撤销，当前聊天与新草稿会保留。");
        String owner = sessionId;
        confirm.setPrimary("放弃任务", () -> {
            if (!owner.equals(sessionId) || running) return;
            try {
                center.discard(owner); recovery = null; recoveryReadFailed = false;
                put(session, "pending", false); addRow("status", "已放弃任务并清除恢复记录。已完成的操作不会撤销。");
                confirm.dismiss(); save(); render(); updateControls(); banner("恢复记录已清除，可以发送新草稿。", false);
            } catch (java.io.IOException error) { confirm.setError("无法清除恢复记录，请重试。"); }
        });
        confirm.setSecondary("保留任务", confirm::dismiss); confirm.show();
    }

    private void openTools() {
        DialogUi.Sheet sheet = sheet("本机能力", "设备工具", "状态查询可直接在手机完成；模型选择工具时，涉及权限或用户选择的步骤会由设备再次确认。");
        sheet.content.addView(activity.popupUi.actionLink("Agent 执行过程", activity.showFullProcess() ? "full · 完整过程" : "summary · 摘要", () -> {
            sheet.dismiss(); activity.openProcessSettings();
        }));
        sheet.content.addView(activity.popupUi.actionLink("手机 Agent 自检", "查看实际权限、配置与未验证项，进入对应设置后重查", () -> { sheet.dismiss(); openReadiness(); }));
        sheet.content.addView(activity.popupUi.actionLink("微信发消息", "使用通信应用服务或已有微信专用服务；输入“给张三发微信说我六点到”", () -> {
            sheet.dismiss(); Dialog owner = dialog; String id = sessionId;
            activity.wechatMessages.showSetup(owner, () -> dialog == owner && owner.isShowing() && id.equals(sessionId));
        }));
        sheet.content.addView(activity.popupUi.actionLink("通信应用发消息", "QQ 或其他应用：用应用名给联系人发消息说正文；界面无法核对时停止", () -> {
            sheet.dismiss(); Dialog owner = dialog; String id = sessionId;
            activity.wechatMessages.showGeneralSetup(owner, () -> dialog == owner && owner.isShowing() && id.equals(sessionId));
        }));
        sheet.content.addView(activity.popupUi.actionLink("查看实际内存", "将问题填入草稿，不会立即执行", () -> { sheet.dismiss(); fill("这台手机还剩多少内存"); }));
        sheet.content.addView(activity.popupUi.actionLink("手机 Shell 查询", "填入示例，可改成要查询的设备信息", () -> { sheet.dismiss(); fill("请用手机 Shell 执行 getprop ro.product.model，告诉我输出。"); }));
        sheet.content.addView(activity.popupUi.actionLink("查看手机状态", "内存、存储、电池与温度", () -> { sheet.dismiss(); fill("/手机 状态"); }));
        sheet.content.addView(activity.popupUi.actionLink("查看当前页面", "Root 单次截图，预览后发给本轮模型", () -> {
            sheet.dismiss(); fill("请查看我的手机当前页面，告诉我屏幕上显示了什么。");
        }));
        sheet.content.addView(activity.popupUi.actionLink("性能短时复查", "将 /手机 性能复查 填入草稿；发送后比较约 3 秒内的实际变化", () -> { sheet.dismiss(); fill("/手机 性能复查"); }));
        sheet.content.addView(activity.popupUi.actionLink("网络检查", "离线查看网络，打开系统设置后比较实际变化", () -> { sheet.dismiss(); openNetwork(); }));
        sheet.content.addView(activity.popupUi.actionLink("系统设置", "打开声音、省电模式、日期和时间等页面", () -> { sheet.dismiss(); openSystemScreens(); }));
        sheet.content.addView(activity.popupUi.actionLink("手机任务中心", "查看 AI Anywhere 正在处理、可继续和等待确认的本机任务", () -> { sheet.dismiss(); openTaskCenter(); }));
        sheet.content.addView(activity.popupUi.actionLink("助理与研究", "从当前屏幕或选定网页、PDF 开始", ()->{sheet.dismiss();activity.workspaces.assist.open();}));
        sheet.content.addView(activity.popupUi.actionLink("文件与媒体制作", "制作会议纪要、Excel、图片或视频", ()->{sheet.dismiss();activity.workspaces.media.open();}));
        sheet.content.addView(activity.popupUi.actionLink("对话 Linux 沙箱", "此对话的离线工作区", ()->{sheet.dismiss();activity.workspaces.linux.open("local:"+sessionId,"");}));
        sheet.content.addView(activity.popupUi.actionLink("电话和手机数据", "SIM 拨号、跟进草稿和限时勿扰", ()->{sheet.dismiss();activity.workspaces.phone.open();}));
        sheet.content.addView(activity.popupUi.actionLink("应用内页面导航", "在指定应用打开设置、收藏等普通页面", ()->{sheet.dismiss();activity.workspaces.navigation.open();}));
        sheet.content.addView(activity.popupUi.actionLink("每日应用签到", "选择应用与时间，查看每个应用的签到回执", ()->{sheet.dismiss();activity.workspaces.checkins.open();}));
        sheet.content.addView(activity.popupUi.actionLink("本机小工具", "喝水记录、自建表单与价格提醒", ()->{sheet.dismiss();activity.workspaces.minis.open();}));
        sheet.content.addView(activity.popupUi.actionLink("手机应用", "离线查找、打开应用，或预览后交接文字与 HTTPS 链接", () -> { sheet.dismiss(); appsUi.open(); }));
        sheet.content.addView(activity.popupUi.actionLink("分享或打开文件", "只选一个本机文件，核对目标与真实类型后交接", () -> { sheet.dismiss(); openFileActions(); }));
        sheet.content.addView(activity.popupUi.actionLink("查看文本或日志", "本机预览，选中的摘录追加到草稿后再决定是否发送", () -> { sheet.dismiss(); openTextPreview(); }));
        sheet.content.addView(activity.popupUi.actionLink("媒体播放", "控制当前播放器，查看媒体音量", () -> { sheet.dismiss(); LocalAgentMedia.show(activity); }));
        sheet.content.addView(activity.popupUi.actionLink("浏览网页", "在可见的网页中阅读，并选择带回聊天的正文", () -> {
            sheet.dismiss(); new LocalAgentBrowser(activity).open("", this::openWithDraft);
        }));
        sheet.content.addView(activity.popupUi.actionLink("网页搜索", "用默认浏览器搜索；无需模型，搜索词只交给必应网页", () -> {
            sheet.dismiss(); openWebSearchForm();
        }));
        sheet.content.addView(activity.popupUi.actionLink("阅读 PDF", "预览并选择最多 4 页，在同一条消息中比较或提问", () -> {
            sheet.dismiss(); openPdf();
        }));
        sheet.content.addView(activity.popupUi.actionLink("本机提醒", "设置到点通知，查看或取消已保存的提醒", () -> {
            sheet.dismiss(); new LocalAgentReminderUi(activity).open();
        }));
        sheet.content.addView(activity.popupUi.actionLink("时钟与日历", "打开系统页面，设置闹钟、计时器或日历事项", () -> {
            sheet.dismiss(); new LocalAgentOrganizerUi(activity).open();
        }));
        sheet.content.addView(activity.popupUi.label("你可以用普通语言提出任务。文件选择、应用操作和其他工具的具体范围由实际提供的工具决定；需要你操作时会显示说明。"));
        sheet.setSecondary("关闭", sheet::dismiss); sheet.show();
    }
    private void openSystemScreens() {
        DialogUi.Sheet menu = sheet("设备工具", "系统设置", "选择要打开的系统页面。");
        for (LocalAgentSystemScreen screen : LocalAgentSystemScreen.values()) {
            if (screen == LocalAgentSystemScreen.NETWORK || screen == LocalAgentSystemScreen.ALARMS
                    || screen == LocalAgentSystemScreen.CALENDAR) continue;
            menu.content.addView(activity.popupUi.actionLink(screen.label, null, () -> {
                try { activity.startActivity(screen.intent()); }
                catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                    menu.setError("这台手机没有提供可打开的「" + screen.label + "」页面。");
                }
            }));
        }
        menu.setSecondary("关闭", menu::dismiss);
        menu.show();
    }
    private void openWebSearchForm() {
        if (!canStartPhoneAction()) return;
        Dialog owner = dialog; String id = sessionId;
        DialogUi.Sheet form = sheet("设备工具", "网页搜索", "搜索词将交给系统浏览器打开必应；不会发给聊天模型。原对话草稿不变。");
        EditText keyword = activity.popupUi.field("网页搜索关键词", "", false);
        keyword.setContentDescription("网页搜索关键词"); form.content.addView(keyword);
        form.setPrimary("在浏览器中搜索", () -> {
            if (dialog != owner || !id.equals(sessionId) || !activity.foreground) { form.dismiss(); return; }
            String command = "网页搜索 " + keyword.getText().toString();
            try { PhoneWebSearch.parse(command); }
            catch (IllegalArgumentException invalid) { form.setError(invalid.getMessage()); return; }
            form.dismiss(); openHumanWebSearch(command);
        });
        form.setSecondary("取消", form::dismiss); form.show();
    }
    private void openHumanWebSearch(String command) {
        Dialog owner = dialog; String id = sessionId; boolean[] recorded = {false};
        activity.phoneWebSearch.fromComposer(command, owner, () -> dialog == owner && owner.isShowing()
                && id.equals(sessionId) && !id.equals(deletingSession), result -> {
            if (!recorded[0]) { recorded[0] = true; addQuestion(command); }
            addRow("status", result); save(); render(); banner(result, false);
        });
    }

    private void openNetwork() {
        if (dialog == null || !dialog.isShowing() || sessionId.equals(deletingSession)) return;
        Dialog owner = dialog; String id = sessionId;
        networkUi.open(() -> dialog == owner && owner.isShowing() && id.equals(sessionId) && !id.equals(deletingSession), this::networkReceipt);
    }
    private void openReadiness() {
        if (dialog == null || !dialog.isShowing() || sessionId.equals(deletingSession)) return;
        Dialog owner = dialog; String id = sessionId;
        java.util.function.BooleanSupplier current = () -> dialog == owner && owner.isShowing() && id.equals(sessionId) && !id.equals(deletingSession);
        readinessUi.open(current, report -> {
            if (!current.getAsBoolean()) return;
            JSONObject item = row("readiness", report); put(item, "agentReadiness", true); transcript.put(item);
            save(); render(); banner("自检已更新 · 仅保存在本机对话，未发送给模型", false);
        });
    }
    private void openFileActions() {
        DialogUi.Sheet menu = sheet("设备工具", "分享或打开文件", "先用系统选择器选一个文件，再选择当前资料中支持这个文件类型的应用。不会把文件内容发给模型。");
        menu.content.addView(activity.popupUi.actionLink("分享一个文件", null, () -> { menu.dismiss(); openFileHandoff(new LocalAgentFileQuery.Request("", LocalAgentFileShare.Mode.SHARE, true)); }));
        menu.content.addView(activity.popupUi.actionLink("用应用打开文件", null, () -> { menu.dismiss(); openFileHandoff(new LocalAgentFileQuery.Request("", LocalAgentFileShare.Mode.OPEN, true)); }));
        menu.setSecondary("取消", menu::dismiss); menu.show();
    }
    private void openFileHandoff(LocalAgentFileQuery.Request request) {
        if (dialog == null || !dialog.isShowing() || !activity.foreground || sessionId.equals(deletingSession)) return;
        if (running || center.isRunning(sessionId)) { banner("请等当前任务结束后再选择文件。草稿已保留。", false); return; }
        if (request.workProfile) { banner("文件交接只支持当前资料，不会改用工作应用的个人副本。草稿已保留。", true); return; }
        queueUi.pause(); Dialog owner = dialog; String id = sessionId;
        java.util.function.BooleanSupplier current = () -> dialog == owner && owner.isShowing() && id.equals(sessionId) && !id.equals(deletingSession);
        fileShareUi.open(request.query, false, request.mode, current, receipt -> {
            if (!current.getAsBoolean()) return;
            addRow("status", receipt); save(); render(); banner(receipt, false);
        });
    }
    private void openTextPreview() {
        if (dialog == null || !dialog.isShowing() || input == null || sessionId.equals(deletingSession)) return;
        if (textPreview != null) textPreview.close();
        Dialog owner = dialog; String id = sessionId;
        textPreview = new LocalAgentTextPreviewUi(activity, excerpt -> {
            if (dialog != owner || !owner.isShowing() || !id.equals(sessionId) || input == null || id.equals(deletingSession)) return;
            try { fill(appendExcerpt(input.getText().toString(), excerpt)); save(); banner("摘录已追加到可编辑草稿，尚未发送。", false); }
            catch (IllegalArgumentException tooLong) { banner(tooLong.getMessage(), true); }
        });
        textPreview.open();
    }
    static String appendExcerpt(String draft, String excerpt) {
        if (excerpt == null || excerpt.isEmpty()) return draft;
        if (excerpt.length() > 32000) throw new IllegalArgumentException("所选摘录超过 32000 字符，请缩小选取范围。原草稿未改变。");
        String result = draft + (draft.isEmpty() ? "" : "\n\n") + excerpt;
        if (result.length() > 64000) throw new IllegalArgumentException("追加后草稿超过 64000 字符，请先整理草稿。原内容未改变。");
        return result;
    }
    private void openAppLink(LocalAgentAppLinkQuery.Request request) {
        if (dialog == null || !dialog.isShowing() || !activity.foreground || sessionId.equals(deletingSession)) return;
        if (running || center.isRunning(sessionId)) { banner("请等当前任务结束后再打开链接。草稿已保留。", false); return; }
        if (request.workProfile) { banner("此入口只支持当前资料，不能向工作资料中的应用交接链接；没有改用个人副本。草稿已保留。", true); return; }
        queueUi.pause();
        appsUi.openLink(request);
    }
    private boolean canStartPhoneAction() {
        if (dialog == null || !dialog.isShowing() || !activity.foreground || sessionId.equals(deletingSession)) return false;
        if (running || center.isRunning(sessionId) || recovery != null || recoveryReadFailed) {
            banner("请先结束、继续或放弃当前任务，再执行新的手机操作。草稿已保留。", false); return false;
        }
        if (selectedAttachment != null || attachmentRead != null) {
            banner("这个手机操作不使用附件，请先发送或移除附件。草稿与附件已保留。", false); return false;
        }
        queueUi.pause(); return true;
    }
    private void previewPhoneClock(LocalAgentPhoneTask task, String question) {
        if (!canStartPhoneAction()) return;
        Dialog owner = dialog; String id = sessionId; boolean[] received = {false};
        java.util.function.BooleanSupplier current = () -> dialog == owner && owner.isShowing() && id.equals(sessionId)
                && !id.equals(deletingSession) && !running;
        task.preview(activity, current, receipt -> {
            if (!current.getAsBoolean() || received[0]) return;
            received[0] = true;
            addQuestion(question); addRow("status", receipt); save(); render();
            banner(receipt + " 原目标保留在草稿，未自动重复执行。", false);
        }, this::sheet);
    }
    private void openPhoneApp(String name, String question) {
        if (!canStartPhoneAction()) return;
        Dialog owner = dialog; String id = sessionId;
        appsUi.openLaunch(name, receipt -> {
            if (dialog != owner || !owner.isShowing() || !id.equals(sessionId) || id.equals(deletingSession)) return;
            addQuestion(question); addRow("status", receipt); save(); render(); banner(receipt, false);
        });
    }
    void networkReceipt(String text) {
        if (dialog == null || !dialog.isShowing() || !activity.foreground || sessionId.equals(deletingSession) || text == null || text.isEmpty()) return;
        addRow("network", text); save(); render();
    }
    static Set<String> currentNetworkReceipts(JSONArray transcript) {
        Set<String> found = new LinkedHashSet<>();
        for (int i = transcript.length() - 1; i >= 0; i--) {
            JSONObject item = transcript.optJSONObject(i); if (item == null) continue;
            if (item.optString("role").equals("user")) break;
            if (item.optString("role").equals("network")) found.add(item.optString("text"));
        }
        return found;
    }
    private void fill(String text) { if (input != null) { input.setText(text); input.setSelection(input.length()); input.requestFocus(); } }
    private void voice() {
        if (input == null) return;
        Dialog owner = dialog; String id = sessionId; String draft = input.getText().toString();
        activity.agentInputs.voice(value -> {
            if (dialog == owner && id.equals(sessionId) && input != null && draft.equals(input.getText().toString())) {
                fill(draft.trim().isEmpty() ? value : draft + "\n" + value);
            } else activity.notice("语音结果未替换已经改变的草稿。");
        });
    }
    private void openSkills() {
        if (running) { banner("请先停止当前任务，再更换技能与知识。", false); return; }
        String owner = sessionId;
        skills.openPicker(new LinkedHashSet<>(selectedSkills), chosen -> {
            if (!owner.equals(sessionId)) return;
            selectedSkills.clear(); selectedSkills.addAll(chosen); save(); updateControls();
        });
    }
    private void openMemory() {
        if (running) { banner("请先停止当前任务，再更换记忆与资料。", false); return; }
        String owner = sessionId;
        memory.openPicker(new LinkedHashSet<>(selectedMemory), chosen -> {
            if (!owner.equals(sessionId)) return;
            selectedMemory.clear(); selectedMemory.addAll(chosen); save(); updateControls();
        });
    }

    private void openChatOptions() {
        DialogUi.Sheet options = sheet("手机 Agent", "对话选项", null);
        addChatOption(options, "对话", null, this::openSessions);
        addChatOption(options, "新建", null, this::newChat);
        addChatOption(options, "任务", null, this::openTaskCenter);
        addChatOption(options, "队列", queueUi.label(), queueUi::open);
        addChatOption(options, "设备工具", null, this::openTools);
        addChatOption(options, "技能与知识", selectedSkills.isEmpty() ? null : "已选 " + selectedSkills.size() + " 项", this::openSkills);
        addChatOption(options, "记忆与资料", selectedMemory.isEmpty() ? null : "已选 " + selectedMemory.size() + " 项", this::openMemory);
        addChatOption(options, "选择图片", null, () -> pickAttachment(true));
        options.setSecondary("关闭", options::dismiss);
        options.show();
    }

    private void addChatOption(DialogUi.Sheet options, String name, String detail, Runnable action) {
        View row = activity.popupUi.actionLink(name, detail, () -> { options.dismiss(); action.run(); });
        row.setContentDescription(name);
        options.content.addView(row);
    }

    void openModelSettings() {
        if (running) { banner("请先停止当前任务，再修改模型。", false); return; }
        modelProfiles.openActiveEditor();
    }

    private void updateModelLabel(LocalAgentCredentials.Snapshot saved) {
        long revision = ++labelRevision;
        if (saved != null) {
            displayModel(saved);
            return;
        }
        modelReady = false;
        updateControls();
        modelProfiles.readForChat(models -> {
            if (revision == labelRevision && dialog != null && dialog.isShowing()) displayModel(models);
        });
    }

    private void displayModel(LocalAgentCredentials.Snapshot models) {
        modelReady = true;
        if (models != null) {
            LocalAgentCredentials.Profile profile = models.active();
            LocalAgentCredentials.Profile vision = models.vision();
            computerVision = vision != null && vision.config.isComputerModel();
            modelButton.setText(profile == null ? "选用模型" : profile.name);
            modelButton.setContentDescription(profile == null ? "选用模型" : "模型设置，" + profile.name + "，" + profile.config.model);
            textRecipient = profile == null ? "请先选用模型" : "文字模型 · " + profile.name + "（" + profile.config.model + "）";
            visionRecipient = vision == null ? visionUnavailable(models) : "图片模型 · " + vision.name + "（" + vision.config.model + "）";
        } else {
            computerVision = false;
            textRecipient = visionRecipient = "无法读取模型配置";
            modelButton.setText("重新配置模型");
            modelButton.setContentDescription("重新配置模型");
            banner("模型凭据暂不可读，请重新配置。", true);
        }
        updateRecipient();
    }

    private void updateRecipient() {
        if (selectedAttachment != null) {
            String destination = !modelReady ? "正在读取模型配置…" : selectedAttachment.usesVision() ? visionRecipient : textRecipient;
            attachmentLabel.setText(destination);
            attachmentLabel.setTooltipText(destination);
            if (modelReady && computerVision && selectedAttachment.pickedPdf != null && attachmentRead == null)
                readPickedAttachment(selectedAttachment.pickedPdf, false);
        }
        updateControls();
    }

    private static String visionUnavailable(LocalAgentCredentials.Snapshot models) {
        return models.visionMode == LocalAgentCredentials.VisionMode.OFF
                ? "图片理解已关闭，可在「模型设置 → 模型分工」中开启"
                : "请在「模型设置 → 模型分工」中选择图片模型";
    }

    private void newChat() {
        if (running) { banner("请先停止当前任务，再新建对话。", false); return; }
        dismissChat(); load(""); showChat();
    }
    private Map<String,String> chatTitles() {
        Map<String,String> titles = new LinkedHashMap<>();
        JSONArray index = array(store.getString("index", "[]"));
        for (int i = 0; i < index.length(); i++) {
            String id = index.optString(i);
            JSONObject saved = object(store.getString("chat:" + id, "{}"));
            if (!id.isEmpty() && id.equals(saved.optString("id"))) titles.put(id, saved.optString("title", "新对话"));
        }
        return titles;
    }
    private void openTaskCenter() {
        if (dialog == null) return;
        if (taskCenterSheet != null) taskCenterSheet.dismiss();
        DialogUi.Sheet list = sheet("手机 Agent", "手机任务中心", "查看这部手机上正在处理或等待恢复的任务。打开列表不会继续任务，也不会请求模型。");
        taskCenterSheet = list;
        list.setPrimary("刷新", this::openTaskCenter); list.setSecondary("关闭", list::dismiss); list.show();
        readTasks(list, entries -> {
            list.content.addView(activity.popupUi.actionLink("当前对话队列","查看、调整或开始当前对话的待办消息",() -> {list.dismiss();queueUi.open();}));
            if (entries.isEmpty()) list.content.addView(activity.popupUi.label("暂无正在处理或待恢复的任务。"));
            for (LocalAgentTaskCenter.Entry entry : entries) {
                String updated = entry.updatedAt > 0 ? " · " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new java.util.Date(entry.updatedAt)) : "";
                View item = activity.popupUi.actionLink(entry.title, entry.status + updated + "\n" + entry.detail, () -> {
                    list.dismiss(); openTaskDetails(entry.sessionId);
                });
                item.setContentDescription("任务：" + entry.title + "，" + entry.status);
                list.content.addView(item);
            }
        });
    }
    private void readTasks(DialogUi.Sheet owner, java.util.function.Consumer<List<LocalAgentTaskCenter.Entry>> received) {
        Map<String,String> titles = chatTitles();
        Dialog ownerChat = dialog;
        owner.setBusy(true, "正在读取…");
        new Thread(() -> {
            try {
                List<LocalAgentTaskCenter.Entry> entries = center.list(titles);
                activity.syncHandler.post(() -> {
                    if (!owner.dialog.isShowing() || dialog != ownerChat) return;
                    owner.setBusy(false, null); received.accept(entries);
                });
            } catch (java.io.IOException error) {
                activity.syncHandler.post(() -> { if (owner.dialog.isShowing() && dialog == ownerChat) { owner.setBusy(false, null); owner.setError("任务记录暂时无法读取，请稍后刷新。没有开始任何任务。"); } });
            }
        }, "local-agent-task-list").start();
    }
    private void openTaskDetails(String taskSession) {
        DialogUi.Sheet detail = sheet("手机任务中心", "任务详情", "先检查状态，再选择操作。切换对话或复用问题不会自动发送。");
        detail.setSecondary("返回任务中心", () -> { detail.dismiss(); openTaskCenter(); }); detail.show();
        readTasks(detail, entries -> {
            LocalAgentTaskCenter.Entry found = null;
            for (LocalAgentTaskCenter.Entry entry : entries) if (taskSession.equals(entry.sessionId)) { found = entry; break; }
            if (found == null) { detail.content.addView(activity.popupUi.label("这项任务已结束或已移除，可返回任务中心刷新。")); return; }
            final LocalAgentTaskCenter.Entry entry = found;
            detail.content.addView(activity.popupUi.label(entry.title + "\n" + entry.status + "\n\n" + entry.detail));
            if (entry.canOpenChat()) detail.content.addView(activity.popupUi.actionLink(entry.state == LocalAgentTaskCenter.State.RUNNING ? "返回处理中的对话" : "打开原对话",
                    "保留当前文字草稿，只切换到任务所属对话", () -> switchToTask(entry, detail)));
            if (entry.state != LocalAgentTaskCenter.State.RUNNING && entry.state != LocalAgentTaskCenter.State.UNAVAILABLE && entry.state != LocalAgentTaskCenter.State.ORPHAN && entry.state != LocalAgentTaskCenter.State.QUEUED) {
                detail.content.addView(activity.popupUi.actionLink("复用为新草稿", "在新对话中填入原问题，不会自动发送或删除原任务", () -> reuseTask(entry, detail)));
            }
            if (entry.canDiscard()) detail.content.addView(activity.popupUi.actionLink("放弃任务", "只清除这项任务的恢复记录，已完成的操作不会撤销", () -> discardTask(entry, detail)));
        });
    }
    private boolean protectAttachment(DialogUi.Sheet from) {
        if (selectedAttachment == null && attachmentRead == null) return false;
        DialogUi.Sheet info = sheet("保留草稿", "当前草稿有附件", "请先发送或移除附件后切换对话。文字草稿会保留。");
        info.setPrimary("返回当前草稿", () -> { info.dismiss(); from.dismiss(); }); info.show(); return true;
    }
    private void switchToTask(LocalAgentTaskCenter.Entry entry, DialogUi.Sheet from) {
        if (entry.sessionId.equals(sessionId)) { from.dismiss(); return; }
        if (protectAttachment(from)) return;
        Runnable open = () -> {
            JSONObject record = object(store.getString("chat:" + entry.sessionId, "{}"));
            if (!entry.sessionId.equals(record.optString("id"))) { from.setError("原对话已不存在。请刷新任务中心；不会自动重建对话。"); return; }
            if (!save(true)) { from.setError("当前草稿未能保存，请稍后重试。"); return; }
            from.dismiss(); dismissChat(); load(entry.sessionId); showChat();
        };
        if (!running) { open.run(); return; }
        DialogUi.Sheet confirm = sheet("切换任务", "停止当前任务并切换？", "当前对话仍在处理中。停止后打开所选任务的原对话，当前文字草稿和已保存的执行记录会保留。");
        confirm.setPrimary("停止并切换", () -> { confirm.dismiss(); stopRun(false); open.run(); });
        confirm.setSecondary("留在当前任务", confirm::dismiss); confirm.show();
    }
    private void reuseTask(LocalAgentTaskCenter.Entry entry, DialogUi.Sheet from) {
        if (protectAttachment(from)) return;
        if (readingTaskQuestion == from) return;
        readingTaskQuestion = from;
        Dialog ownerChat = dialog; String ownerSession = sessionId;
        from.setBusy(true, "正在读取原问题…");
        new Thread(() -> {
            try {
                LocalAgentCheckpoint.Snapshot original = checkpoints.load(entry.sessionId);
                activity.syncHandler.post(() -> {
                    if (readingTaskQuestion == from) readingTaskQuestion = null;
                    if (!from.dialog.isShowing() || dialog != ownerChat || !sessionId.equals(ownerSession)) return;
                    from.setBusy(false, null);
                    if (original == null || !original.taskId.equals(entry.taskId)) { from.setError("任务记录已经变化，请返回任务中心刷新。"); return; }
                    if (!save(true)) { from.setError("当前草稿未能保存，请稍后重试。"); return; }
                    if (!running) { from.dismiss(); openWithDraft(original.userText); return; }
                    DialogUi.Sheet confirm = sheet("复用任务", "停止当前任务并打开新草稿？", "当前对话仍在处理中。只有确认后才停止它，并在新对话填入所选任务的原问题；不会自动发送。");
                    confirm.setPrimary("停止并打开草稿", () -> {
                        if (dialog != ownerChat || !sessionId.equals(ownerSession)) return;
                        confirm.dismiss(); from.dismiss(); stopRun(false); openWithDraft(original.userText);
                    });
                    confirm.setSecondary("继续当前任务", confirm::dismiss); confirm.show();
                });
            } catch (java.io.IOException error) {
                activity.syncHandler.post(() -> {
                    if (readingTaskQuestion == from) readingTaskQuestion = null;
                    if (from.dialog.isShowing() && dialog == ownerChat) { from.setBusy(false, null); from.setError("原问题暂时无法读取，没有开始任何任务。"); }
                });
            }
        }, "local-agent-task-question").start();
    }
    private void discardTask(LocalAgentTaskCenter.Entry entry, DialogUi.Sheet from) {
        DialogUi.Sheet confirm = sheet("手机任务中心", "放弃这项任务？", "只清除「" + entry.title + "」的恢复记录。原对话和所有草稿保留，已经完成的操作不会撤销。");
        confirm.setPrimary("放弃任务", () -> {
            Dialog ownerChat = dialog; long ownerRun = runId;
            confirm.setBusy(true, "正在清除…"); confirm.setSecondary("关闭", confirm::dismiss);
            new Thread(() -> {
                try {
                    center.discard(entry);
                    activity.syncHandler.post(() -> {
                        if (dialog != ownerChat) return;
                        if (entry.sessionId.equals(sessionId) && ownerRun == runId && !running && !center.isRunning(sessionId)
                                && (recovery == null || recovery.taskId.equals(entry.taskId))) {
                            recovery = null; recoveryReadFailed = false; updateControls();
                        }
                        if (confirm.dialog.isShowing()) { confirm.dismiss(); from.dismiss(); openTaskCenter(); }
                    });
                } catch (java.io.IOException error) {
                    activity.syncHandler.post(() -> {
                        if (!confirm.dialog.isShowing() || dialog != ownerChat) return;
                        confirm.setBusy(false, null); confirm.setSecondary("保留任务", confirm::dismiss);
                        confirm.setError("任务记录已变化、仍在处理或无法清除。请返回任务中心刷新，未删除其他任务。");
                    });
                }
            }, "local-agent-task-discard").start();
        });
        confirm.setSecondary("保留任务", confirm::dismiss); confirm.show();
    }
    private void openSessions() {
        if (running) { banner("请先停止当前任务，再切换对话。", false); return; }
        DialogUi.Sheet sheet = sheet("手机 Agent", "本机对话", "记录保存在这部手机，不依赖电脑或团队账号。");
        JSONArray index = array(store.getString("index", "[]"));
        for (int i = index.length() - 1; i >= 0; i--) {
            String id = index.optString(i);
            JSONObject record = object(store.getString("chat:" + id, "{}"));
            if (record.optString("id").isEmpty()) continue;
            sheet.content.addView(activity.popupUi.actionLink(record.optString("title", "新对话"), id.equals(sessionId) ? "当前对话" : "保存在本机", () -> {
                sheet.dismiss(); dismissChat(); load(id); showChat();
            }));
        }
        sheet.content.addView(activity.popupUi.actionLink("删除当前对话", "只删除这部手机上的当前记录", () -> {
            sheet.dismiss();
            DialogUi.Sheet confirm = sheet("本机对话", "删除当前对话？", "这会删除当前聊天记录、草稿和待办队列，模型凭据与技能不会改变。已完成的实际操作不会撤销。");
            confirm.setPrimary("删除", () -> { confirm.dismiss(); deleteCurrent(); });
            confirm.setSecondary("取消", confirm::dismiss); confirm.show();
        }));
        sheet.setPrimary("新建对话", () -> { sheet.dismiss(); newChat(); });
        sheet.setSecondary("关闭", sheet::dismiss); sheet.show();
    }
    private void deleteCurrent() {
        if(!deletingSession.isEmpty())return;
        if(running || center.isRunning(sessionId)){banner("任务仍在处理或停止收尾，请稍后再删除对话。",false);return;}
        final String removedId=sessionId;
        deletingSession=removedId;updateControls();banner("正在删除当前聊天和待办队列…",false);
        queueUi.deleteSession(removedId,center,removed -> {
            deletingSession="";
            if(!removed){if(removedId.equals(sessionId)){refreshRecovery();updateControls();banner("任务记录仍在处理或无法清除，对话已保留，请稍后再试。",true);}return;}
            JSONArray old=array(store.getString("index","[]")),next=new JSONArray();
            for(int i=0;i<old.length();i++)if(!removedId.equals(old.optString(i)))next.put(old.optString(i));
            SharedPreferences.Editor editor = store.edit().remove("chat:" + removedId).remove("draft:" + removedId)
                    .putString("index", next.toString());
            if(removedId.equals(store.getString("selected","")))editor.remove("selected");
            if(!editor.commit()){if(removedId.equals(sessionId)){refreshRecovery();updateControls();banner("对话删除尚未保存，请重试。",true);}return;}
            if(removedId.equals(sessionId)){
                boolean showing=dialog!=null && dialog.isShowing();
                dismissChat();load("");if(showing)showChat();
            }
        });
    }
    private JSONObject storedChat(String id) {
        JSONObject record = object(store.getString("chat:" + id, "{}"));
        String draft = store.getString("draft:" + id, null);
        if (draft != null) put(record, "draft", draft);
        return record;
    }

    private void load(String id) {
        session = storedChat(id);
        if (id.isEmpty() || !id.equals(session.optString("id"))) {
            id = UUID.randomUUID().toString(); session = new JSONObject(); put(session, "id", id); put(session, "title", "新对话");
            JSONArray index = array(store.getString("index", "[]")); index.put(id); store.edit().putString("index", index.toString()).apply();
        }
        sessionId = id;
        flightRow = null;
        JSONArray previous = session.optJSONArray("history");
        history = previous == null ? new JSONArray() : storedHistory(previous);
        put(session, "history", history);
        transcript = session.optJSONArray("transcript"); if (transcript == null) transcript = new JSONArray();
        selectedSkills.clear(); JSONArray chosen = session.optJSONArray("skills");
        if (chosen != null) for (int i = 0; i < chosen.length(); i++) selectedSkills.add(chosen.optString(i));
        selectedMemory.clear(); JSONArray memories = session.optJSONArray("memory");
        if (memories != null) for (int i = 0; i < memories.length(); i++) selectedMemory.add(memories.optString(i));
        refreshRecovery();
        if (session.optBoolean("pending")) { addRow("status", recovery != null ? "上次任务已中断，请检查下方恢复记录；不会自动继续。" : "上次任务随应用关闭而中断，未自动重试。"); put(session, "pending", false); }
        save();
    }
    private void save() {
        save(false);
    }
    private boolean save(boolean durable) {
        if (session == null || sessionId.isEmpty()) return true;
        // History is replaced on completion. Receipts and tool status only change the transcript.
        if (session.optJSONArray("history") != history) {
            history = storedHistory(history);
            put(session, "history", history);
        }
        put(session, "transcript", transcript);
        JSONArray chosen = new JSONArray(); for (String id : selectedSkills) chosen.put(id); put(session, "skills", chosen);
        JSONArray memories = new JSONArray(); for (String id : selectedMemory) memories.put(id); put(session, "memory", memories);
        SharedPreferences.Editor editor = store.edit().putString("chat:" + sessionId, session.toString())
                .remove("draft:" + sessionId).putString("selected", sessionId);
        if (durable) return editor.commit();
        editor.apply(); return true;
    }
    private void addRow(String role, String text) { transcript.put(row(role, text)); }
    private void addQuestion(String text) {
        addRow("user", text);
        scroll.showLatest();
    }
    void refreshProcessView() { if (dialog != null && dialog.isShowing()) render(); }
    private static boolean isModelRoundNotice(String text) {
        return text.startsWith("正在请求模型（第 ") && text.endsWith(" 轮）…");
    }
    /** Keep the reader in place during updates, including when the keyboard changes the viewport. */
    private final class ConversationScroll extends ScrollView {
        static final int INITIAL_ROWS = 40, PAGE_SIZE = 64;
        final Button latest;
        boolean following = true;
        boolean jumpRequested, unread;
        JSONArray rendered;
        int first, count;
        boolean full;
        private JSONObject anchor;
        private int anchorOffset;
        private long lastMoveTime;

        ConversationScroll() {
            super(LocalAgentUi.this.activity);
            latest = ChatSurfaceUi.pillButton(activity, palette, "", false, false, this::showLatest);
            latest.setMinHeight(dp(40));
            latest.setVisibility(GONE);
            styleLatest();
        }

        private void styleLatest() {
            int ink = unread ? palette.primaryCtaInk : palette.text;
            int fill = unread ? palette.primaryCtaFill : palette.dialogStart;
            String label = unread ? "有新消息" : "回到最新";
            boolean compact = getResources().getDisplayMetrics().widthPixels < dp(480);
            latest.setContentDescription(label);
            latest.setTooltipText(label);
            latest.setText(compact ? "" : label);
            latest.setCompoundDrawablePadding(compact ? 0 : dp(3));
            latest.setPadding(dp(11), dp(6), dp(11), dp(6));
            latest.setTextColor(ink);
            latest.setCompoundDrawablesRelative(ChatSurfaceUi.icon(activity, UiIcon.Shape.CHEVRON_DOWN, ink, 18), null, null, null);
            latest.setBackground(ChatSurfaceUi.ripple(activity, palette, fill | 0xff000000, palette.rim, DesignTokens.RADIUS_PILL));
        }

        void noteReply() {
            if (following || unread) return;
            unread = true;
            styleLatest();
        }

        void showLatest() {
            jumpRequested = true;
            requestLayout();
        }

        int pageStart(int end, boolean details) {
            int remaining = end == transcript.length() ? INITIAL_ROWS : PAGE_SIZE;
            for (int i = end - 1; i >= 0; i--) {
                if (visibleRow(transcript.optJSONObject(i), details) && --remaining == 0) return i;
            }
            return 0;
        }

        void rememberPosition(boolean details) {
            if (following || jumpRequested) return;
            for (int i = 0; i < rows.getChildCount(); i++) {
                View v = rows.getChildAt(i);
                if (v.getBottom() <= getScrollY() || !(v.getTag() instanceof JSONObject)) continue;
                JSONObject item = (JSONObject) v.getTag();
                if (!visibleRow(item, details)) continue;
                anchor = item;
                anchorOffset = v.getTop() - getScrollY();
                return;
            }
        }

        private void readEarlier() {
            if (scroll != this || first == 0 || getScrollY() > dp(72) || jumpRequested) return;
            rememberPosition(full);
            int end = first;
            first = pageStart(end, full);
            renderRows(first, end, 0, full, false);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            boolean pin = following;
            super.onLayout(changed, l, t, r, b);
            if (pin || jumpRequested) scrollTo(0, getChildAt(0).getHeight());
            else if (anchor != null) {
                View row = getChildAt(0).findViewWithTag(anchor);
                if (row != null) {
                    scrollTo(0, row.getTop() - anchorOffset);
                    fling(0);
                }
            }
            anchor = null;
            if (jumpRequested) {
                // Stop an upward fling at the new bottom, after the outgoing row has been measured.
                jumpRequested = false;
                fling(0);
            }
            updatePosition();
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) lastMoveTime = 0;
            if (action == android.view.MotionEvent.ACTION_MOVE) lastMoveTime = event.getEventTime();
            // Some devices retain the last drag velocity across a stationary hold with no MOVE events.
            boolean held = action == android.view.MotionEvent.ACTION_UP && lastMoveTime != 0
                    && event.getEventTime() - lastMoveTime >= android.view.ViewConfiguration.getTapTimeout();
            boolean handled = super.onTouchEvent(event);
            if (held && handled) fling(0);
            return handled;
        }

        @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            updatePosition();
            if (first > 0 && oldY > dp(72) && y <= dp(72)) post(this::readEarlier);
        }

        private void updatePosition() {
            int remaining = getChildAt(0).getHeight() - getHeight() - getScrollY();
            following = remaining <= dp(2);
            if (following && unread) {
                unread = false;
                styleLatest();
            }
            latest.setVisibility(unread || remaining > dp(48) ? VISIBLE : GONE);
        }
    }

    private static boolean visibleRow(JSONObject item, boolean full) {
        if (item == null) return false;
        String role = item.optString("role");
        if (role.equals("event")) return full && !isModelRoundNotice(item.optString("text"));
        return full || !role.equals("tool");
    }

    private void render() {
        if (rows == null) return;
        // Keep the complete log for storage and model context. Build only the newest page on open.
        boolean full = activity.showFullProcess();
        boolean same = scroll.rendered == transcript && scroll.count > 0 && scroll.count <= transcript.length();
        boolean append = same && scroll.full == full;
        if (!append) {
            if (same) scroll.rememberPosition(full);
            int start = scroll.pageStart(transcript.length(), full);
            scroll.first = same ? Math.min(start, scroll.first) : start;
            rows.removeAllViews();
        }
        if (transcript.length() == 0) {
            TextView intro = text("可以查询这部手机的状态，也可以选择模型开始聊天。", 14, palette.muted);
            intro.setPadding(dp(6), dp(16), dp(6), 0);
            rows.addView(intro);
        }
        renderRows(append ? scroll.count : scroll.first, transcript.length(), rows.getChildCount(), full, append);
        scroll.rendered = transcript;
        scroll.count = transcript.length();
        scroll.full = full;
    }

    private void renderRows(int start, int end, int index, boolean full, boolean append) {
        for (int i = start; i < end; i++) {
            JSONObject item = transcript.optJSONObject(i);
            if (!visibleRow(item, full)) continue;
            String role = item.optString("role"), value = item.optString("text");
            if (append && (role.equals("assistant") || role.equals("error"))) scroll.noteReply();
            boolean own = role.equals("user"), event = role.equals("event"), error = role.equals("error");
            TextView body = text(value, event ? 12 : 16, own ? palette.userText : error ? palette.error : event ? palette.muted : palette.text);
            body.setTextIsSelectable(true);
            body.setLineSpacing(dp(3), 1.03f);
            if (!event && !error) ReplyText.applyLinks(activity, body, value, own ? (palette.isObsidianMist ? palette.glow : palette.userText) : palette.accent);
            boolean chat = own || role.equals("assistant");
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(chat ? -2 : -1, -2);
            layout.gravity = own ? Gravity.END : Gravity.START;
            layout.topMargin = dp(8);
            if (own) {
                LinearLayout card = outgoingBubble(body, item);
                card.setTag(item);
                rows.addView(card, index++, layout);
                if (item == flightRow && send != null) {
                    send.arrive(Long.toString(runId), card);
                }
            } else {
                if (!event) {
                    layout.setMarginEnd(dp(14));
                    body.setBackground(ChatSurfaceUi.bubble(activity, palette, false));
                }
                body.setPadding(dp(14), dp(11), dp(14), dp(11));
                body.setTag(item);
                rows.addView(body, index++, layout);
            }
            if (role.equals("network") || item.optBoolean("networkCheck"))
                rows.addView(pill("网络检查与设置", this::openNetwork), index++);
            if (item.optBoolean("agentReadiness")) rows.addView(pill("查看自检与修复入口", this::openReadiness), index++);
        }
    }

    private LinearLayout outgoingBubble(TextView body, JSONObject item) {
        LinearLayout card = new LinearLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Use the actual chat column after insets, rotation and split-screen resizing.
                if (MeasureSpec.getMode(widthSpec) == MeasureSpec.AT_MOST) {
                    int limit = Math.round(MeasureSpec.getSize(widthSpec) * 0.8f);
                    widthSpec = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setBaselineAligned(false);
        card.setGravity(Gravity.BOTTOM);
        card.setBackground(ChatSurfaceUi.bubble(activity, palette, true));
        long sentAt = item.optLong("sentAt");
        card.setPaddingRelative(dp(14), dp(10), dp(sentAt > 0 ? 10 : 14), dp(10));
        // Only the text may shrink. Keep the receipt next to the bottom line.
        LinearLayout.LayoutParams content = new LinearLayout.LayoutParams(-2, -2, 1f);
        if (sentAt > 0) content.setMarginEnd(dp(5));
        card.addView(body, content);
        if (sentAt > 0) appendReceipt(card, item);
        return card;
    }

    private void appendReceipt(LinearLayout card, JSONObject item) {
        long received = item.optLong("receivedAt");
        MessageReceipt.append(card, "", received > 0, received > 0 ? received : item.optLong("sentAt"), palette.userMeta);
    }

    private void updateControls() {
        if (send == null || input == null) return;
        boolean active = center.isRunning(sessionId);
        composer.setTaskRunning(running || active);
        boolean adding=queueUi.queueing();
        boolean enabled = adding ? attachmentRead==null && selectedAttachment==null && !input.getText().toString().trim().isEmpty()
                : !running && !active && recovery == null && !recoveryReadFailed && attachmentRead == null && (selectedAttachment != null || !input.getText().toString().trim().isEmpty());
        enabled=enabled && modelReady && !sessionId.equals(deletingSession);
        attachButton.setEnabled(modelReady && !adding && !running && !active && recovery == null && !recoveryReadFailed && attachmentRead == null);
        if (send.isEnabled() != enabled) {
            send.setEnabled(enabled);
            ChatSurfaceUi.styleSendButton(activity, send, palette, enabled, false);
        }
        send.setContentDescription(adding?"加入待办队列":"发送给手机 Agent"); stop.setVisibility(running ? View.VISIBLE : View.GONE);
        recoveryPanel.setVisibility(!running && (active || recovery != null || recoveryReadFailed) ? View.VISIBLE : View.GONE);
        abandonTask.setVisibility(active ? View.GONE : View.VISIBLE);
        if (active && !running) {
            recoveryText.setText("任务仍在处理或停止收尾。可打开任务中心检查最新状态，暂不继续或放弃。");
            continueTask.setVisibility(View.GONE); copyTask.setVisibility(View.GONE);
        } else if (recovery != null) {
            recoveryText.setText(recovery.notice());
            continueTask.setText("COMPLETE".equals(recovery.stage) ? "接收结果" : "继续任务"); continueTask.setVisibility(recovery.canResume() ? View.VISIBLE : View.GONE);
            copyTask.setVisibility(View.VISIBLE);
        } else if (recoveryReadFailed) {
            recoveryText.setText("恢复记录暂时无法读取。可重新检查，或放弃这项记录；不会自动重新执行。");
            continueTask.setText("重新检查"); continueTask.setVisibility(View.VISIBLE); copyTask.setVisibility(View.GONE);
        }
    }
    private void banner(String text, boolean error) {
        if (status == null) return;
        status.setText(text);
        ChatSurfaceUi.styleBanner(activity, status, palette, error);
        status.setVisibility(View.VISIBLE);
        if (!running && !error) {
            TextView notice = status;
            CharSequence message = notice.getText();
            notice.postDelayed(() -> {
                if (!running && notice.getText() == message) notice.setVisibility(View.GONE);
            }, 4000);
        }
    }
    private Button pill(String text, Runnable action) { return ChatSurfaceUi.pillButton(activity, palette, text, false, false, action); }
    private TextView text(String value, float size, int color) { TextView view = new TextView(activity); view.setText(value); view.setTextSize(size); view.setTextColor(color); return view; }
    private int dp(int n) { return activity.dp(n); }
    private DialogUi.Sheet sheet(String eyebrow, String title, String description) {
        DialogUi.Sheet sheet = activity.popupUi.create(eyebrow, title, description); sheets.add(sheet);
        sheet.dialog.setOnDismissListener(ignored -> sheets.remove(sheet)); return sheet;
    }
    private void closeSheets() { activity.phoneWebSearch.cancelOwner(dialog); activity.wechatMessages.cancelOwner(dialog); readinessUi.close(); fileShareUi.close(); if(textPreview!=null)textPreview.close(); networkUi.close(); appsUi.close(); modelProfiles.close(); usageUi.close(); queueUi.close(); skills.close(); memory.close(); if (pdf != null) pdf.close(); for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss(); sheets.clear(); }
    private void dismissChat() { clearAttachment(); closeSheets(); if (dialog != null) { dialog.setOnDismissListener(null); dialog.dismiss(); dialog = null; } }
    void close() { stopRun(false); save(); dismissChat(); input = null; rows = null; scroll = null; status = null; }
    void pause() { queueUi.pause(); readinessUi.pause(); fileShareUi.pause(); appsUi.pause(); networkUi.pause(); tools.onPause(); }
    void resume() { tools.onResume(); readinessUi.resume(); fileShareUi.resume(); networkUi.resume(); if(dialog!=null)queueUi.refresh(); }
    boolean onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        return tools.onRequestPermissionsResult(request, permissions, results);
    }
    boolean onActivityResult(int request, int result, Intent data) {
        if (readinessUi.onActivityResult(request, result, data)) return true;
        if (fileShareUi.onActivityResult(request, result, data)) return true;
        if (textPreview != null && textPreview.onActivityResult(request, result, data)) return true;
        if (networkUi.onActivityResult(request, result, data)) return true;
        if (pdf != null && pdf.onActivityResult(request, result, data)) return true;
        if (request != PICK_IMAGE && request != PICK_ATTACHMENT) return tools.onActivityResult(request, result, data);
        String owner = attachmentPickerSession;
        attachmentPickerSession = null;
        if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null || dialog == null || !sessionId.equals(owner)) return true;
        readPickedAttachment(data.getData(), request == PICK_IMAGE);
        return true;
    }
    private void readPickedAttachment(android.net.Uri uri, boolean imageOnly) {
        if (attachmentRead != null) attachmentRead.cancel();
        final String owner = sessionId;
        final boolean computer = computerVision;
        AttachmentRead task = new AttachmentRead();
        attachmentRead = task;
        updateControls();
        banner("正在读取附件…", false);
        task.thread = new Thread(() -> {
            try {
                LocalAgentAttachment attachment = imageOnly
                        ? new LocalAgentAttachment("", LocalAgentImage.read(activity, uri, task))
                        : LocalAgentPickedFile.read(activity, uri, task, computer);
                activity.syncHandler.post(() -> {
                    if (attachmentRead != task || task.isCancelled() || dialog == null || !sessionId.equals(owner)) return;
                    attachmentRead = null;
                    if (attachment == null) {
                        banner(computer ? "请选取要给电脑模型查看的页面（整份直发上限为 8 页、2 MiB 页面图片）。"
                                : "整份 PDF 超过当前附件上限，请选择需要发送的页面。", false);
                        updateControls();
                        openPdf(uri);
                    } else showAttachment(attachment);
                });
            } catch (Exception error) {
                activity.syncHandler.post(() -> {
                    if (attachmentRead != task) return;
                    attachmentRead = null;
                    updateControls();
                    String reason = error instanceof java.io.IOException ? error.getMessage() : null;
                    banner(reason == null || reason.isEmpty() ? "附件读取失败，请重新选择。" : reason, true);
                });
            }
        }, "local-agent-attachment");
        task.thread.start();
    }
    private void pickAttachment(boolean imagesOnly) {
        if (dialog == null || attachmentRead != null) return;
        draftRevision++;
        attachmentPickerSession = sessionId;
        // Some Android document providers label Word and TXT as generic binary data.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(imagesOnly ? "image/*" : "*/*");
        try { activity.startActivityForResult(intent, imagesOnly ? PICK_IMAGE : PICK_ATTACHMENT); }
        catch (ActivityNotFoundException | SecurityException error) {
            attachmentPickerSession = null;
            banner("系统文件选择器不可用。", true);
        }
    }
    private void openPdf() { openPdf(null); }
    private void openPdf(android.net.Uri selected) {
        if (dialog == null) return;
        draftRevision++;
        Dialog owner = dialog; String id = sessionId;
        if (pdf != null) pdf.close();
        pdf = new LocalAgentPdfUi(activity, attachment -> {
            if (dialog != owner || !id.equals(sessionId)) return;
            clearAttachment(); showAttachment(attachment);
        });
        if (selected == null) pdf.open();
        else pdf.openSelected(selected);
    }
    private void showAttachment(LocalAgentAttachment attachment) {
        selectedAttachment = attachment;
        attachmentName.setText(attachment.description());
        attachmentName.setTooltipText(attachment.description());
        imagePreview.setImageDrawable(null);
        imagePreview.setVisibility(attachment.images.isEmpty() ? View.GONE : View.VISIBLE);
        if (!attachment.images.isEmpty()) {
            LocalAgentImage.Image first = attachment.images.get(0);
            imagePreview.setImageBitmap(BitmapFactory.decodeByteArray(first.jpeg, 0, first.jpeg.length));
        }
        updateRemoveLabel();
        attachmentRow.setVisibility(View.VISIBLE);
        status.setVisibility(View.GONE);
        updateRecipient();
    }
    private void clearAttachment() {
        if (attachmentRead != null) { attachmentRead.cancel(); attachmentRead = null; }
        selectedAttachment = null; attachmentPickerSession = null;
        if (imagePreview != null) imagePreview.setImageDrawable(null);
        if (attachmentRow != null) attachmentRow.setVisibility(View.GONE);
        updateControls();
    }
    private static final class AttachmentRead implements LocalAgentRunner.Cancellation {
        private volatile boolean cancelled;
        private Runnable hook;
        Thread thread;
        public boolean isCancelled() { return cancelled; }
        public void throwIfCancelled() throws java.io.InterruptedIOException { if (cancelled) throw new java.io.InterruptedIOException("Image read cancelled"); }
        public synchronized void onCancel(Runnable value) { hook = value; if (cancelled && hook != null) hook.run(); }
        synchronized void cancel() { cancelled = true; if (hook != null) hook.run(); if (thread != null) thread.interrupt(); }
    }

    // Scope full-text recall to completed turns from this conversation and this exact model configuration.
    static LocalAgentHistoryRead priorTurns(JSONArray messages, LocalAgentRunner.Config config) {
        JSONArray allowed = new JSONArray();
        if (config != null) {
            String owner = config.historyOwner();
            for (int start = 0; start < messages.length();) {
                JSONObject first = messages.optJSONObject(start);
                int end = start + 1;
                boolean sameContinuation = true;
                while (end < messages.length()) {
                    JSONObject row = messages.optJSONObject(end);
                    if (isUserMessage(row)) {
                        if (!Boolean.TRUE.equals(row.opt("_localHistoryContinuation"))) break;
                        sameContinuation &= owner.equals(row.optString("_localHistoryOwner"));
                    }
                    end++;
                }
                if (isUserMessage(first) && !Boolean.TRUE.equals(first.opt("_localHistoryContinuation")) && sameContinuation && (first.has("_localHistoryOwner")
                        ? owner.equals(first.optString("_localHistoryOwner"))
                        : matchesLegacyTurn(messages, start + 1, end, config))) {
                    for (int i = start; i < end; i++) allowed.put(messages.opt(i));
                }
                start = end;
            }
        }
        return LocalAgentHistoryRead.capture(allowed);
    }

    private static boolean isUserMessage(JSONObject row) {
        return row != null && "user".equals(row.optString("role"));
    }

    // Old chats carry provider attribution only on some adapters. Require evidence for every assistant reply.
    private static boolean matchesLegacyTurn(JSONArray messages, int start, int end, LocalAgentRunner.Config config) {
        String key;
        switch (config.provider) {
            case ANTHROPIC: key = "_localAnthropic"; break;
            case GEMINI: key = "_localGemini"; break;
            case OPENAI_RESPONSES: key = "_localResponses"; break;
            default: return false;
        }
        boolean found = false;
        for (int i = start; i < end; i++) {
            JSONObject row = messages.optJSONObject(i);
            if (row == null || !"assistant".equals(row.optString("role"))) continue;
            JSONObject provenance = row.optJSONObject(key);
            if (provenance == null || !config.matchesSavedProfile(provenance.optString("profileId"))
                    || !config.endpoint.equals(provenance.optString("endpoint")) || !config.model.equals(provenance.optString("model"))) return false;
            found = true;
        }
        return found;
    }

    // Keep the provider's call/result pairing, but a subsequent turn must request its own history page.
    static void omitRecalledText(JSONArray messages) {
        for (int i = 0; i < messages.length(); i++) {
            JSONObject row = messages.optJSONObject(i);
            if (row != null && "tool".equals(row.optString("role")) && row.optBoolean("_localHistoryReceipt"))
                put(row, "content", "已回读本机历史。本页原文只用于当轮回答。");
        }
    }

    private static JSONArray storedHistory(JSONArray messages) {
        JSONArray saved = LocalAgentImage.forStorage(messages);
        for (int i = saved.length() - 1; i >= 0; i--) {
            if (turnContext(saved.optJSONObject(i))) saved.remove(i);
        }
        omitRecalledText(saved);
        return saved;
    }

    private static boolean turnContext(JSONObject item) {
        return item != null && "system".equals(item.optString("role"))
                && (item.optString("content").startsWith(KNOWLEDGE_MARKER)
                || item.optString("content").startsWith(MEMORY_MARKER));
    }

    static JSONArray withoutKnowledge(JSONArray messages) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i); if (item == null) continue;
            if (turnContext(item)) continue;
            result.put(object(item.toString()));
        }
        return result;
    }
    private static Set<String> queueReceipts(JSONObject record) {
        Set<String> result=new LinkedHashSet<>();JSONArray saved=record.optJSONArray("queueReceipts");
        if(saved!=null)for(int i=0;i<saved.length();i++)result.add(saved.optString(i));return result;
    }
    private static void addQueueReceipt(JSONObject record,String receipt) {
        if(receipt==null||receipt.isEmpty())return;Set<String> ids=queueReceipts(record);ids.add(receipt);
        JSONArray saved=new JSONArray();for(String id:ids)saved.put(id);put(record,"queueReceipts",saved);
    }
    private static JSONObject message(String role, String content) { JSONObject result = new JSONObject(); put(result, "role", role); put(result, "content", content); return result; }
    private static JSONObject row(String role, String content) { JSONObject result = message(role, content); put(result, "text", content); return result; }
    private static JSONArray array(String value) { try { return new JSONArray(value); } catch (JSONException error) { return new JSONArray(); } }
    private static JSONObject object(String value) { try { return new JSONObject(value); } catch (JSONException error) { return new JSONObject(); } }
    private static void put(JSONObject target, String key, Object value) { try { target.put(key, value); } catch (JSONException error) { throw new IllegalArgumentException("Invalid local chat value", error); } }
}
