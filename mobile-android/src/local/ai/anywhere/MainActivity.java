package local.ai.anywhere;
import android.app.*;import android.os.*;import android.content.*;import android.webkit.*;import android.widget.*;import android.view.*;import org.json.*;import java.util.*;import java.io.*;
public class MainActivity extends Activity {
 final LocalAgentInputs agentInputs = new LocalAgentInputs(this);
 final WechatMessageUi wechatMessages = new WechatMessageUi(this);
 final PhoneWebSearchUi phoneWebSearch = new PhoneWebSearchUi(this);

 final Handler syncHandler=new Handler(android.os.Looper.getMainLooper());
 final SendLedger sends=new SendLedger();
 final Map<String,Integer> requestGenerations=new HashMap<>();
 final Map<String,String> requestDevices=new HashMap<>();
 List<ConversationHistory.Message> historyMessages=new ArrayList<>();
 ScrollView historyScroll;SendFlightButton sendButton;Button modelButton,shellButton;
 String historyRequestId="",historySignature="",conversationTitle="";
 final ConversationHistory.Stream conversationStream=new ConversationHistory.Stream();
 final ConversationHistory.EarlierSummary earlierSummary=new ConversationHistory.EarlierSummary();
 volatile boolean foreground=true;
 boolean historyLoaded=false,historyDirty=false,selectingDevice=false,forceHistoryBottom=false;
 boolean relayAuthenticated=false;
 String teamUsername="";
 private String phoneShellAccount = "";
 private String authenticatedDraftOrigin="", activeDraftKey="";
 private final Map<String,String> sendDraftKeys=new HashMap<>();
 private final Map<String,String> attachmentDraftText=new HashMap<>();
 DialogUi.Sheet teamDialog;
 AssistantChats assistantChats;
 DialogUi.Sheet phoneQuerySheet;
 ChatDiagnosticSession diagnosticSession;
 // Legacy UI classes remain source-compatible; ordinary startup never creates or contacts Mika.
 MikaAppControl mikaControl;
 LocalAgentRelay localAgentRelay;
 LocalAgentUi localAgentUi;
 NativeWorkspaces workspaces;
 volatile DiagnosticScreenshot diagnosticScreenshot;
 private String computerDiagnosticScope = "", computerDiagnosticMessage = "", computerDiagnosticRequest = "";
 private String computerDiagnosticThread = "";
 private int computerDiagnosticImages;
 ResearchRoomUi researchRoom;
 final ProjectAlerts projectAlerts = new ProjectAlerts(this);
 final TaskCenterUi taskCenter = new TaskCenterUi(this);
 Dialog deviceSheet;
 AccountUi accounts;
 ModelUi models;
 LocalShellUi phoneShell;
 TaskNotifications notifications;
 TaskInboxUi taskInbox;
 private Button approvalTasksButton, runningTasksButton, commandCenterButton;
 TaskNotifications.Target notificationTarget;
 TextView approvalStatus;
 String lastPresenceDevice="", lastPresenceRelay="", approvalStatusRequest="";
 boolean lastPresenceOnline=false;
 private static final long HISTORY_SYNC_INTERVAL_MS=1_000;
 private static final long HISTORY_RETRY_INTERVAL_MS=15_000;
 private static final String RELAY_ENGINE_PATH = "/__native/engine.html";
 private static final String DESKTOP_INPUT_PIPE_MISSING="desktop_input_pipe_missing";
 long historyReadStartedAt=0,historyPollAt=0;
 final Runnable historyPoll=()->{historyPollAt=0;readHistory(false);};
 JSONObject permissionConfig;Map<String,String> requestThreads=new HashMap<>();Dialog sessionDrawer;LinearLayout sessionRows;String scannedPair="";DialogUi popupUi;DialogUi.Sheet connectionDialog;String selectedDeviceId="", connectionServerDraft="", connectionPairDraft="";String pendingPairCredential=null;boolean connectionBusy=false, engineLoaded=false, connectAfterLoad=false;Runnable completeConnection;int connectionAttempt=0;WebView engine; LinearLayout root,body;TextView status;EditText draft;String server,thread="";boolean ready=false;int generation=0;long lastRefresh=0;Map<String,String> pending=new HashMap<>();android.content.SharedPreferences prefs;
 private AppPalette palette;
 private EditText sessionSearch;
 private ScrollView sessionList;
 private Button sessionRefresh;
 private SessionPages sessionPages = new SessionPages();
 private TextView appTitle, deviceLabel;
 private LinearLayout deviceControl;
 private Button sessionsButton, moreButton, localAgentButton;
 private BorderBeamCard composer;
 private String workingThread = "";
 private FrameLayout canvas;
 private Button welcomeAction;
 private Button workspaceButton, assistantsButton, promptsButton, imageButton;
 private ImageComposer images;
 private boolean nativeImages, desktopNativeImages, managedNativeImages;
 private boolean desktopFollowupAvailable;
 private boolean currentManaged;
 private long contextTokens = -1, contextWindow = 0;
 private DialogUi.Sheet actionsSheet;
 private AppUpdates appUpdates;
 private String displayedDeviceState = "";
 String agentId = "codex", agentLabel = "Codex", agentTierName = "";
 boolean accountControlAvailable = true, accountQuotaAvailable = true, connectorAllowFullAccess = false;
 String connectorDefaultPermission = "ask";
 private boolean desktopProjectsAvailable;
 private String sessionProjectPath = "", sessionProjectName = "", projectListRequest = "";
 private Button projectFilter;
 private DialogUi.Sheet projectPicker;
 final List<String> allowedRoots = new ArrayList<>();
 JSONObject activeApproval;
 DialogUi.Sheet approvalDialog;
 String promptedApprovalId = "";
 String newSessionRequestId = "", newSessionPendingText = "", newSessionPendingCwd = "";
 private Button secondaryWelcomeAction;

 @Override public void onCreate(Bundle b) {
   palette = AppPalette.read(this);
   FrostedSurface.applyActivityTheme(this, palette);
   super.onCreate(b);
   notifications=new TaskNotifications(this);
   projectAlerts.receive(getIntent());
   LocalAgentReminders.restore(this);
   notificationTarget=notifications.readTarget(getIntent());
   popupUi = new DialogUi(this, palette);
   diagnosticSession = new ChatDiagnosticSession(this);
   localAgentRelay = new LocalAgentRelay(this);
   localAgentUi = new LocalAgentUi(this);
   workspaces = new NativeWorkspaces(this);
   RoutineScheduler.restore(this);
   NativeCheckins.restore(this);
   MiniAppRecordScheduler.restore(this);
   QuietPeriod.restore(this);
   appUpdates = new AppUpdates(this, () -> relayOrigin(server), () -> phoneShellAccount);
   accounts = new AccountUi(this, popupUi, (action, payload) -> {
     if (!ready) throw new IllegalStateException("computer_not_connected");
     return call(action, payload);
   });
   prefs = getPreferences(0);
   assistantChats = new AssistantChats(this);
   researchRoom = new ResearchRoomUi(this);
   selectedDeviceId = prefs.getString("selectedDevice", "");
   thread = prefs.getString("thread:" + selectedDeviceId, "");
   conversationTitle = prefs.getString("title:" + selectedDeviceId, "");
   server=prefs.getString("server","");

   if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
   canvas = new FrameLayout(this);
   root = new LinearLayout(this) {
     @Override protected void onMeasure(int widthSpec, int heightSpec) {
       int width = Math.min(MeasureSpec.getSize(widthSpec), dp(640));
       super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
     }
   };
   root.setOrientation(LinearLayout.VERTICAL);
   root.setPadding(dp(14), dp(6), dp(14), dp(10));
   root.setClipChildren(true); // Clip the scrolling transcript below the fixed header.
   root.setFocusableInTouchMode(true);
   canvas.addView(root, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
   if (Build.VERSION.SDK_INT >= 30) {
     canvas.setOnApplyWindowInsetsListener((view, insets) -> {
       android.graphics.Insets pad = insets.getInsets(
           android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.displayCutout());
       view.setPadding(pad.left, pad.top, pad.right, pad.bottom);
       return android.view.WindowInsets.CONSUMED;
     });
   }
   setContentView(canvas);

   LinearLayout bar = new LinearLayout(this);
   bar.setGravity(Gravity.CENTER_VERTICAL);
   sessionsButton = iconButton("会话", this::openSessions);
   bar.addView(sessionsButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

   deviceControl = new LinearLayout(this);
   deviceControl.setOrientation(LinearLayout.VERTICAL);
   deviceControl.setGravity(Gravity.CENTER_VERTICAL);
   deviceControl.setPaddingRelative(dp(8), dp(2), dp(8), dp(2));
   deviceControl.setMinimumHeight(dp(48));
   deviceControl.setFocusable(true);
   deviceControl.setOnClickListener(ignored -> devices());
   appTitle = text("", 16);
   appTitle.setTextIsSelectable(false);
   appTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
   appTitle.setSingleLine();
   appTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
   appTitle.setPadding(0, 0, 0, 0);
   appTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
   deviceControl.addView(appTitle, new LinearLayout.LayoutParams(-1, -2));

   deviceLabel = new TextView(this);
   deviceLabel.setTextSize(12);
   deviceLabel.setCompoundDrawablePadding(dp(4));
   deviceLabel.setSingleLine();
   deviceLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
   deviceLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
   deviceControl.addView(deviceLabel, new LinearLayout.LayoutParams(-1, -2));
   bar.addView(deviceControl, new LinearLayout.LayoutParams(0, -2, 1f));
   updateConversationHeader();

   assistantsButton = button("助手", () -> { endComputerDiagnostic(); assistantChats.open(); });
   assistantsButton.setSingleLine();
   assistantsButton.setMinimumHeight(dp(48));
   assistantsButton.setPaddingRelative(dp(8), 0, dp(8), 0);
   assistantsButton.setContentDescription("助手");
   bar.addView(assistantsButton, new LinearLayout.LayoutParams(-2, -2));
   workspaceButton = button("工作台", this::openWorkspace);
   workspaceButton.setSingleLine();
   workspaceButton.setMinimumHeight(dp(48));
   workspaceButton.setPaddingRelative(dp(10), 0, dp(10), 0);
   workspaceButton.setContentDescription("协作工作台");
   workspaceButton.setTooltipText("协作工作台");
   bar.addView(workspaceButton, new LinearLayout.LayoutParams(-2, -2));
   moreButton = iconButton("更多操作", this::openActions);
   bar.addView(moreButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
   bar.addOnLayoutChangeListener((v, l, t, r, btm, ol, ot, or, ob) -> {
     // Give the conversation title and execution source room at large font sizes.
     int visibility = r-l < dp(300) * getResources().getConfiguration().fontScale ? View.GONE : View.VISIBLE;
     assistantsButton.setVisibility(visibility);
     workspaceButton.setVisibility(visibility);
   });
   root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

   status = text("请连接服务器并选择电脑", 13);
   status.setTextIsSelectable(false);
   status.setPadding(dp(10), dp(7), dp(10), dp(7));
   status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
   LinearLayout.LayoutParams statusLayout = new LinearLayout.LayoutParams(-1, -2);
   statusLayout.topMargin = dp(4);
   statusLayout.bottomMargin = dp(4);
   LinearLayout taskBar = new LinearLayout(this);
   taskBar.setGravity(Gravity.CENTER_VERTICAL);
   approvalTasksButton = button("", () -> taskInbox.open("approval"));
   runningTasksButton = button("", () -> taskInbox.open("running"));
   localAgentButton = button("手机 Agent", () -> localAgentUi.open());
   localAgentButton.setContentDescription("打开手机 Agent，无需连接电脑");
   commandCenterButton = button("指挥中心", () -> taskCenter.open(false));
   commandCenterButton.setContentDescription("全局任务指挥中心与成果交付");
   for (Button entry : new Button[]{approvalTasksButton, runningTasksButton, commandCenterButton, localAgentButton}) {
     entry.setSingleLine(false);
     entry.setPaddingRelative(dp(4), dp(5), dp(4), dp(5));
     LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -2, 1f);
     if (taskBar.getChildCount() > 0) cell.setMarginStart(dp(4));
     taskBar.addView(entry, cell);
   }
   taskInbox = new TaskInboxUi(this, approvalTasksButton, runningTasksButton);
   root.addView(taskBar, new LinearLayout.LayoutParams(-1, -2));
   root.addView(status, statusLayout);

   approvalStatus=text("",13);
   approvalStatus.setPadding(dp(10),dp(6),dp(10),dp(8));
   approvalStatus.setVisibility(View.GONE);
   approvalStatus.setOnClickListener(ignored -> {
     if (activeApproval != null) openApprovalDialog(activeApproval);
   });
   root.addView(approvalStatus);

   historyScroll = new ScrollView(this);
   historyScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
   body = new LinearLayout(this);
   body.setOrientation(LinearLayout.VERTICAL);
   historyScroll.addView(body);
   historyScroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
     int oldHeight = oldBottom - oldTop;
     if (oldHeight > bottom - top && body.getHeight() - historyScroll.getScrollY() - oldHeight < dp(100)) {
       historyScroll.scrollTo(0, Math.max(0, body.getHeight() - historyScroll.getHeight()));
     }
   });
   root.addView(historyScroll, new LinearLayout.LayoutParams(-1, 0, 1));

   composer = new BorderBeamCard(this);
   composer.setOrientation(LinearLayout.VERTICAL);
   composer.setPadding(dp(10), dp(8), dp(8), dp(8));
   composer.setElevation(0f);
   images = new ImageComposer(this);
   if (b != null) images.pickerScope = b.getString("imagePickerScope");
   composer.addView(images.chip);

   LinearLayout composerMeta = new LinearLayout(this);
   composerMeta.setGravity(Gravity.CENTER_VERTICAL);
   composerMeta.setPadding(dp(2), 0, dp(2), dp(4));
   modelButton = button("模型与思考强度 ▾", () -> models.open());
   modelButton.setSingleLine();
   modelButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
   modelButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
   modelButton.setMinHeight(dp(36));
   modelButton.setMinimumHeight(dp(36));
   modelButton.setPadding(dp(12), dp(4), dp(12), dp(4));
   models = new ModelUi(popupUi, this::call, modelButton);
   FrameLayout modelSlot = new FrameLayout(this);
   modelSlot.addView(modelButton, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
   composerMeta.addView(modelSlot, new LinearLayout.LayoutParams(0, -2, 1f));

   promptsButton = button("指令", this::openQuickPrompts);
   promptsButton.setContentDescription("快捷指令");
   promptsButton.setTooltipText("快捷指令");
   promptsButton.setTextSize(12.5f);
   promptsButton.setMinHeight(dp(36));
   promptsButton.setMinimumHeight(dp(36));
   promptsButton.setPadding(dp(11), dp(4), dp(11), dp(4));
   LinearLayout.LayoutParams promptLayout = new LinearLayout.LayoutParams(-2, -2);
   promptLayout.setMarginStart(dp(6));
   composerMeta.addView(promptsButton, promptLayout);
   composer.addView(composerMeta, new LinearLayout.LayoutParams(-1, -2));

   LinearLayout composerTools = new LinearLayout(this);
   composerTools.setGravity(Gravity.CENTER_VERTICAL);
   imageButton = button("＋", images::pick);
   imageButton.setTextSize(22); imageButton.setPadding(0,0,0,0);
   imageButton.setContentDescription("添加图片或文件"); imageButton.setTooltipText("添加图片或文件");
   composerTools.addView(imageButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
   phoneShell = new LocalShellUi(this, popupUi, (action, payload) -> ready ? call(action, payload) : null,
       (connection, nonce, query) -> diagnosticSession.claimRemote(connection, nonce, query));
   shellButton = iconButton("手机 Shell", phoneShell::open);
   LinearLayout.LayoutParams shellLayout = new LinearLayout.LayoutParams(dp(44), dp(44));
   shellLayout.setMarginStart(dp(4));
   composerTools.addView(shellButton, shellLayout);
   composerTools.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));


   draft = new EditText(this);
   draft.setHint("输入消息…");
   draft.setInputType(android.text.InputType.TYPE_CLASS_TEXT
       | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
       | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
   draft.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
   draft.setMinLines(1);
   draft.setMaxLines(5);
   draft.setMinHeight(dp(44));
   draft.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
   draft.setTextSize(16);
   draft.setPadding(dp(6), dp(6), dp(6), dp(6));
   draft.setBackground(null);
   draft.setText("");
   composer.addView(draft, new LinearLayout.LayoutParams(-1, -2));
   root.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
     int lines = bottom - top < dp(400) ? 2 : 5;
     if (draft.getMaxLines() != lines) draft.setMaxLines(lines);
   });
   sendButton = ChatSurfaceUi.createSendButton(this, palette, this::submit);
   sendButton.setEnabled(android.text.TextUtils.getTrimmedLength(draft.getText()) != 0);
   draft.setOnFocusChangeListener((view, focused) -> {
     styleComposer();
     if (focused && historyScroll != null && body.getHeight() - historyScroll.getScrollY() - historyScroll.getHeight() < dp(140)) {
       historyScroll.post(() -> historyScroll.scrollTo(0, Math.max(0, body.getHeight() - historyScroll.getHeight())));
     }
   });
   draft.addTextChangedListener(new android.text.TextWatcher() {
     @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
     @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
       updateSendEnabled();
     }
     @Override public void afterTextChanged(android.text.Editable text) {}
   });
   LinearLayout.LayoutParams sendLayout = new LinearLayout.LayoutParams(dp(44), dp(44));
   sendLayout.setMarginStart(dp(6));
   composerTools.addView(sendButton, sendLayout);
   composer.addView(composerTools, new LinearLayout.LayoutParams(-1, -2));
   images.bind();
   LinearLayout.LayoutParams composerLayout = new LinearLayout.LayoutParams(-1, -2);
   composerLayout.topMargin = dp(4);
   root.addView(composer, composerLayout);
   applyPalette(palette);
   if (thread.isEmpty()) showNoConversation();
   else showHistoryPlaceholder("等待连接电脑", "连接后将读取最近打开的会话。");
   root.requestFocus();

   initializeRelayEngine();
   if (!server.isEmpty()) loadRelayEngine(null);
   if (b == null) openAgentIntent(getIntent());
 }

 private void openAgentIntent(Intent intent) {
   if(intent!=null && NativeCheckins.OPEN.equals(intent.getAction())){workspaces.checkins.open();return;}
   if(intent!=null && RoutineScheduler.OPEN.equals(intent.getAction())) {workspaces.minis.open();return;}
   if(intent != null && PhoneAgentShortcut.OPEN.equals(intent.getAction())) { localAgentUi.open(); return; }
   if(intent!=null && LocalAgentReminders.OPEN.equals(intent.getAction())){new LocalAgentReminderUi(this).open();return;}
   String shared = LocalAgentInputs.sharedText(intent);
   if (shared != null) {
     if(LocalCodePreview.show(this,shared,()->{}))return;
     if (shared.length() > 32000) { notice("分享的文本超过 32000 字，请选择较短的部分。"); return; }
     localAgentUi.openWithDraft(shared);
   }
 }

 private void initializeRelayEngine() {
   engine = new WebView(this);
   engine.getSettings().setJavaScriptEnabled(true);
   engine.getSettings().setAllowFileAccess(false);
   engine.getSettings().setAllowContentAccess(false);
   engine.addJavascriptInterface(new Bridge(), "Native");
   engine.setWebViewClient(new WebViewClient() {
     @Override public boolean onRenderProcessGone(WebView lost, RenderProcessGoneDetail reason) {
       if(engine==lost) {
         engine=null; engineLoaded=false; connectAfterLoad=false;
         pendingPairCredential=null; lost.destroy();
         if(!isDestroyed() && !isFinishing()) {
           invalidateRelay();
           initializeRelayEngine();
           if(!server.isEmpty())loadRelayEngine(null);
         }
       }
       return true;
     }
     @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
       String path = request.getUrl().getPath();
       if (path == null || !path.startsWith("/__native/")) {
         return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", null,
                 new ByteArrayInputStream(new byte[0]));
       }
       boolean script = path.endsWith(".js");
       try {
         return new WebResourceResponse(script ? "application/javascript" : "text/html", "UTF-8",
                 getAssets().open(script ? "protocol.js" : "engine.html"));
       } catch (IOException error) {
         return null;
       }
     }

     @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
       return true;
     }

     @Override public void onPageFinished(WebView view, String url) {
       String origin = relayOrigin(server);
       if (origin.isEmpty() || !origin.equals(relayOrigin(url))
               || !RELAY_ENGINE_PATH.equals(android.net.Uri.parse(url).getPath())) return;
       engineLoaded = true;
       js("setForeground(" + foreground + ")");
       if (!connectAfterLoad) return;
       connectAfterLoad = false;
       String pairing = pendingPairCredential;
       pendingPairCredential = null;
       if (pairing == null) pairing = getIntent().getStringExtra("pairing");
       getIntent().removeExtra("pairing");
       connectRelay(pairing == null ? "" : pairing);
     }
   });
 }

 private void loadRelayEngine(String pairing) {
   engineLoaded = false;
   connectAfterLoad = true;
   pendingPairCredential = pairing;
   engine.loadUrl(server.replaceAll("/+$", "") + RELAY_ENGINE_PATH);
 }

 private void connectRelay(String pairing) {
   js("connect(" + JSONObject.quote(server) + "," + JSONObject.quote(pairing) + ")");
 }
 int dp(int value) {
   return Math.round(value * getResources().getDisplayMetrics().density);
 }

 private android.graphics.drawable.GradientDrawable surface(int color, int radius) {
   android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
   shape.setColor(color);
   shape.setCornerRadius(dp(radius));
   shape.setStroke(dp(DesignTokens.STROKE_RIM_DP), palette.rim);
   return shape;
 }

 TextView text(String value, int size) {
   TextView view = new TextView(this);
   view.setText(value);
   view.setTextSize(size);
   view.setPadding(dp(12), dp(12), dp(12), dp(12));
   view.setLineSpacing(dp(4), 1f);
   view.setTextIsSelectable(true);
   colorHistory(view);
   return view;
 }

 Button button(String label, Runnable action) {
   Button view = new Button(this);
   view.setText(label);
   view.setTextSize(13);
   view.setAllCaps(false);
   view.setMinHeight(dp(48));
   view.setMinimumWidth(0);
   view.setPadding(dp(12), dp(10), dp(12), dp(10));
   DesignTokens.attachPressScale(view);
   LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
   layout.setMargins(dp(3), dp(5), dp(3), dp(5));
   view.setLayoutParams(layout);
   view.setOnClickListener(ignored -> action.run());
   styleButton(view);
   return view;
 }

 private void styleButton(Button view) {
   view.setTextColor(palette.text);
   view.setBackground(buttonSurface(palette.panelStrongSurface, DesignTokens.RADIUS_PILL));
 }

 private Button iconButton(String label, Runnable action) {
   Button view = button("", action);
   view.setContentDescription(label);
   view.setTooltipText(label);
   view.setMinHeight(dp(44));
   view.setPadding(dp(11), 0, dp(11), 0);
   return view;
 }

 private void setIcon(Button view, UiIcon.Shape shape, int color, int size) {
   view.setCompoundDrawablesRelative(icon(shape, color, size), null, null, null);
 }

 private UiIcon icon(UiIcon.Shape shape, int color, int size) {
   UiIcon icon = new UiIcon(shape, color);
   icon.setBounds(0, 0, dp(size), dp(size));
   return icon;
 }

 private void styleSendButton() {
   ChatSurfaceUi.styleSendButton(this, sendButton, palette, sendButton.isEnabled(), false);
 }

 private void styleComposer() {
   boolean focused = draft.hasFocus();
   composer.setElevation(0f);
   composer.setBackground(ChatSurfaceUi.rounded(this,
       focused ? palette.panelStrongSurface : palette.panelSurface,
       focused ? palette.glowRim : palette.rim,
       DesignTokens.RADIUS_PANEL));
 }

 private void updateDeviceIndicator() {
   String state = ready ? "电脑已连接" : selectingDevice || connectionBusy ? "正在连接"
       : relayAuthenticated ? "中继已连接" : "未连接";
   String label = deviceLabel.getText().toString();
   String description = appTitle.getText() + "，" + label + "，" + state + "。切换电脑";
   if (description.equals(displayedDeviceState)) return;
   displayedDeviceState = description;
   int dotColor = ready ? palette.online
       : selectingDevice || connectionBusy || relayAuthenticated ? palette.connecting : palette.hint;
   deviceLabel.setCompoundDrawablesRelative(icon(UiIcon.Shape.DOT, dotColor, 7), null,
       icon(UiIcon.Shape.CHEVRON_DOWN, palette.muted, 13), null);
   deviceControl.setContentDescription(description);
 }

 private android.graphics.drawable.RippleDrawable buttonSurface(int color, int radius) {
   return new android.graphics.drawable.RippleDrawable(
       android.content.res.ColorStateList.valueOf(palette.ripple), surface(color, radius), null);
 }

 private void styleHeaderButton(Button view, boolean primary) {
   android.graphics.drawable.GradientDrawable fill = ChatSurfaceUi.rounded(this,
       primary ? palette.primaryCtaFill : palette.panelSurface,
       primary ? android.graphics.Color.TRANSPARENT : palette.rim,
       DesignTokens.RADIUS_PILL);
   int rippleColor = primary ? (palette.primaryCtaInk & 0x00ffffff) | 0x26000000 : palette.ripple;
   view.setBackgroundTintList(null);
   view.setBackground(new android.graphics.drawable.RippleDrawable(
       android.content.res.ColorStateList.valueOf(rippleColor), fill, null));
   DesignTokens.attachPressScale(view);
 }

 private void applyPalette(AppPalette choice) {
   if (palette.day != choice.day) FrostedSurface.applyActivityTheme(this, choice);
   palette = choice;
   popupUi.setPalette(choice);
   int padH = dp(choice.compact ? DesignTokens.SPACE_MARGIN_COMPACT : DesignTokens.SPACE_MARGIN);
   root.setPadding(padH, dp(choice.compact ? 4 : 6), padH, dp(choice.compact ? 6 : 10));
   status.setPadding(dp(choice.compact ? 8 : 10), dp(choice.compact ? 5 : 7),
       dp(choice.compact ? 8 : 10), dp(choice.compact ? 5 : 7));
   canvas.setBackground(DesignTokens.canvasBackground(choice));
   choice.applySystemBars(getWindow());
   colorHistory(appTitle);
   status.setTextColor(choice.muted);
   status.setBackground(ChatSurfaceUi.rounded(this, choice.panelSurface, choice.divider, DesignTokens.RADIUS_ICON_TILE));
   approvalTasksButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.well, choice.glowRim, DesignTokens.RADIUS_PILL));
   approvalTasksButton.setTextColor(choice.isObsidianMist ? choice.text : choice.selectedMuted);
   runningTasksButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   runningTasksButton.setTextColor(choice.text);
   localAgentButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   localAgentButton.setTextColor(choice.text);
   commandCenterButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.well, choice.glowRim, DesignTokens.RADIUS_PILL));
   commandCenterButton.setTextColor(choice.accent);
   approvalStatus.setTextColor(choice.accent);
   imageButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   imageButton.setTextColor(choice.iconTint); images.label.setTextColor(choice.text); images.append.setTextColor(choice.accent);
   images.remove.setTextColor(choice.muted);
   styleHeaderButton(sessionsButton, false);
   setIcon(sessionsButton, UiIcon.Shape.SESSIONS, choice.iconTint, 22);
   deviceControl.setBackground(ChatSurfaceUi.ripple(this, choice, android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT, DesignTokens.RADIUS_ICON_TILE));
   deviceLabel.setTextColor(choice.muted);
   assistantsButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   assistantsButton.setTextColor(choice.text);
   workspaceButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.well, choice.glowRim, DesignTokens.RADIUS_PILL));
   workspaceButton.setTextColor(choice.isObsidianMist ? choice.text : choice.selectedMuted);
   displayedDeviceState = "";
   updateDeviceIndicator();
   styleHeaderButton(moreButton, false);
   setIcon(moreButton, UiIcon.Shape.MORE, choice.iconTint, 22);
   styleComposer();
   draft.setTextColor(choice.text);
   draft.setHintTextColor(choice.tertiary);
   draft.setHighlightColor(choice.highlight);
   if (Build.VERSION.SDK_INT >= 29) {
     android.graphics.drawable.GradientDrawable cursor = new android.graphics.drawable.GradientDrawable();
     cursor.setColor(choice.glow);
     cursor.setSize(dp(2), dp(24));
     draft.setTextCursorDrawable(cursor);
   }
   styleSendButton();
   modelButton.setTextColor(choice.text);
   modelButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   shellButton.setTextColor(choice.text);
   shellButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   setIcon(shellButton, UiIcon.Shape.TERMINAL, choice.iconTint, 22);
   if (promptsButton != null) {
     promptsButton.setTextColor(choice.text);
     promptsButton.setBackground(ChatSurfaceUi.ripple(this, choice, choice.panelSurface, choice.rim, DesignTokens.RADIUS_PILL));
   }
   colorHistory(body);
   if (welcomeAction != null) styleWelcomeAction();
 }

 void openResearchRoom() { endComputerDiagnostic(); researchRoom.open(false); }
 void openCourtRoom() { endComputerDiagnostic(); researchRoom.open(true); }

 private void openActions() {
   if (actionsSheet != null && actionsSheet.dialog.isShowing()) return;
   DialogUi.Sheet sheet = popupUi.create("", "更多操作", "");
   actionsSheet = sheet;
   sheet.dialog.setOnDismissListener(dialog -> { if (actionsSheet == sheet) actionsSheet = null; });
   if (workspaceButton.getVisibility() == View.GONE) {
     addActionRow(sheet, "助手", () -> { endComputerDiagnostic(); assistantChats.open(); }, "协作工作台", this::openWorkspace);
   }
   addActionRow(sheet, "任务指挥中心", () -> taskCenter.open(false), "成果交付中心", () -> taskCenter.open(true));
   addActionRow(sheet, "资料聊天室", this::openResearchRoom, "三省六部聊天室", this::openCourtRoom);
   addActionRow(sheet, "连接", this::connection, "刷新", this::refresh);
   addActionRow(sheet, "权限", this::readPermissions, accountControlAvailable ? "账号" : "状态", () -> {
     if (!ready) { notice("请先连接电脑"); return; }
     if (accountControlAvailable) accounts.open();
     else openAgentInfo();
   });
   addActionRow(sheet, "通知", this::notificationSettings, "停止任务", this::stopTurn);
   int usage = contextUsagePercent();
   addActionRow(sheet, usage < 0 ? "主题与遥测" : "主题与遥测 · " + usage + "%", this::openWorkbenchSuite, "快捷指令", this::openQuickPrompts);
   sheet.content.addView(popupUi.actionLink("手机诊断授权", null, () -> {
     sheet.dismiss();
     openDiagnosticAuthorization();
   }));
   sheet.content.addView(popupUi.actionLink("检查应用更新", null, () -> {
     sheet.dismiss();
     appUpdates.check(true);
   }));
   if (!teamUsername.isEmpty()) sheet.content.addView(popupUi.actionLink("退出团队账号", null, () -> {
     sheet.dismiss();
     confirmTeamLogout();
   }));

   LinearLayout appearance = new LinearLayout(this);
   appearance.setGravity(Gravity.CENTER_VERTICAL);
   appearance.addView(popupUi.label("外观 · " + palette.label()), new LinearLayout.LayoutParams(0, -2, 1f));
   ThemeSwitch themeSwitch = new ThemeSwitch(this, palette.day, day -> {
     AppPalette choice = palette.withMode(this, day);
     choice.save(this);
     applyPalette(choice);
     sheet.dismiss();
   });
   appearance.addView(themeSwitch, new LinearLayout.LayoutParams(dp(76), dp(48)));
   appearance.setPadding(dp(12), dp(4), dp(6), 0);
   sheet.content.addView(appearance, new LinearLayout.LayoutParams(-1, -2));
   sheet.show();
 }

 boolean showFullProcess() {
   return prefs.getBoolean("agentFullProcess", prefs.getBoolean("codexFullHistory", true));
 }

 void openProcessSettings() {
   DialogUi.Sheet sheet=popupUi.create("会话设置", "Agent 执行过程", "应用于这部手机上的聊天");
   boolean full=showFullProcess();
   sheet.content.addView(popupUi.actionCard("summary · 摘要", "显示提问、诊断状态和最终回复", !full,
       () -> setProcessView(sheet,false)));
   sheet.content.addView(popupUi.actionCard("full · 完整过程", "展开 Agent 提供的进度、工具记录和手机诊断输出", full,
       () -> setProcessView(sheet,true)));
   sheet.show();
 }

 private void setProcessView(DialogUi.Sheet sheet,boolean full) {
   sheet.dismiss();
   if(full==showFullProcess())return;
   prefs.edit().putBoolean("agentFullProcess",full).apply();
   if(localAgentUi!=null)localAgentUi.refreshProcessView();
   if(!thread.isEmpty()){
     earlierSummary.clear();
     historyRequestId="";
     renderConversation(false);
     readHistory(false);
   }
 }

 private void openWorkspace() {
   if (server.isEmpty()) {
     connection();
     return;
   }
   android.net.Uri workspace = android.net.Uri.parse(server).buildUpon().path("/workspace").build();
   try {
     startActivity(new Intent(Intent.ACTION_VIEW, workspace));
   } catch (ActivityNotFoundException missingBrowser) {
     notice("请先安装可打开协作工作台的浏览器");
   }
 }

 private String formatCompactTokens(long tokens) {
   if (tokens >= 1_000_000L) return String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0);
   if (tokens >= 1_000L) return Math.round(tokens / 1_000.0) + "K";
   return String.valueOf(tokens);
 }

 private int contextUsagePercent() {
   if (contextTokens < 0 || contextWindow <= 0) return -1;
   return (int) Math.min(100L, Math.max(0L, Math.round(contextTokens * 100.0 / contextWindow)));
 }

 private void applyPaletteChoice(AppPalette choice) {
   choice.save(this);
   applyPalette(choice);
 }

 private void openWorkbenchSuite() {
   DialogUi.Sheet sheet = popupUi.create(agentLabel, "工作台套件 · 遥测与外观",
       contextTokens >= 0
           ? "当前上下文：" + formatCompactTokens(contextTokens)
               + (contextWindow > 0 ? " / " + formatCompactTokens(contextWindow) + " (" + contextUsagePercent() + "%)" : " Token")
           : null);
   sheet.content.addView(popupUi.actionLink("Agent 执行过程",
       showFullProcess() ? "full · 完整过程" : "summary · 摘要", () -> {
         sheet.dismiss();
         openProcessSettings();
       }));
   int percent = contextUsagePercent();
   if (percent >= 0) {
     String summary = "上下文占用 " + percent + "% · " + contextTokens + (contextWindow > 0 ? " / " + contextWindow : "") + " Token";
     sheet.content.addView(popupUi.actionCard(
         percent >= 80 ? "上下文接近上限，建议精简或新开会话" : "上下文状态良好",
         summary, false, () -> {}));
   }
   if (ready) {
     sheet.content.addView(popupUi.actionCard(
         accountControlAvailable ? "Codex 额度与账号" : "执行后端与额度",
         accountControlAvailable ? "查看实际返回的额度窗口与当前登录身份" : "查看 " + agentLabel + " 额度、状态与授权目录",
         false, () -> {
           sheet.dismiss();
           if (accountControlAvailable) accounts.open();
           else openAgentInfo();
         }));
   }
   sheet.content.addView(popupUi.actionCard("GitHub 主题", "选择深色与浅色配色，或导入自定义主题",
       palette.preset.startsWith("github-") || AppPalette.PRESET_IMPORTED.equals(palette.preset), () -> {
         sheet.dismiss();
         new AndroidThemeUi(this, popupUi).open(palette, this::applyPaletteChoice);
       }));
   sheet.content.addView(popupUi.label("界面主题"));
   for (GithubThemes.Theme theme : GithubThemes.graphite(this)) {
     sheet.content.addView(popupUi.actionCard(theme.name, null, theme.id.equals(palette.preset), () -> {
       applyPaletteChoice(palette.withGithubTheme(theme));
       sheet.dismiss();
       openWorkbenchSuite();
     }));
   }
   String[] presets = { AppPalette.PRESET_OBSIDIAN, AppPalette.PRESET_WARM, AppPalette.PRESET_CRYSTAL, AppPalette.PRESET_ALABASTER };
   String[] titles = { "黑曜深邃", "暖炭柔暗", "晴空冰晶", "暖玉素笺" };
   String[] details = { "黑曜冷雾 · 霜玻璃微光", "低蓝光暖炭 · 夜间护眼", "冰川浅雾 · 通透冷白玻璃", "纸感柔和暖玉 · 长时间阅读" };
   for (int i = 0; i < presets.length; i++) {
     String presetId = presets[i];
     sheet.content.addView(popupUi.actionCard(titles[i], details[i], presetId.equals(palette.preset), () -> {
       applyPaletteChoice(palette.withPreset(presetId));
       sheet.dismiss();
       openWorkbenchSuite();
     }));
   }
   sheet.content.addView(popupUi.actionCard(
       palette.compact ? "紧凑排版 · 已开启" : "紧凑排版 · 标准",
       "收紧页面外边距与状态栏高度，同屏显示更多对话内容",
       palette.compact, () -> {
         applyPaletteChoice(palette.withDensity(!palette.compact));
         sheet.dismiss();
         openWorkbenchSuite();
       }));
   sheet.setPrimary("完成", sheet::dismiss);
   sheet.show();
 }

 private void openQuickPrompts() {
   DialogUi.Sheet sheet = popupUi.create("快捷指令", "快速插入常用提示词", "点击后自动填入输入框，方便手机端单手发起任务。");
   String[][] items = {
     { "交给手机 Agent 执行", "/手机任务 " },
     { "排查这部手机", "/排查 " },
     { "总结当前进展", "请用 3 条要点总结目前进展、关键结论和下一步建议。" },
     { "分析并修复问题", "请定位当前问题的根本原因，给出最小改动方案并直接修复。" },
     { "检查最近改动", "请检查最近的代码改动，重点确认边界条件、异常处理与兼容性。" },
     { "补充并运行测试", "请为当前改动补充单元或集成测试，并运行测试确认全部通过。" }
   };
   for (String[] item : items) {
     sheet.content.addView(popupUi.actionCard(item[0], item[1], false, () -> {
       String current = draft.getText().toString();
       String next = current.trim().isEmpty() ? item[1] : current + (current.endsWith("\n") ? "" : "\n") + item[1];
       if ("/排查 ".equals(item[1])) next = current.trim().startsWith("/排查 ") ? current : item[1] + current.trim();
       if ("/手机任务 ".equals(item[1])) next = LocalAgentPhoneTask.goal(current) == null ? item[1] + current.trim() : current;
       draft.setText(next);
       draft.setSelection(next.length());
       draft.requestFocus();
       sheet.dismiss();
     }));
   }
   sheet.setPrimary("关闭", sheet::dismiss);
   sheet.show();
 }

 private void addActionRow(DialogUi.Sheet sheet, String first, Runnable firstAction,
     String second, Runnable secondAction) {
   LinearLayout row = new LinearLayout(this);
   addTool(row, first, () -> { sheet.dismiss(); firstAction.run(); });
   addTool(row, second, () -> { sheet.dismiss(); secondAction.run(); });
   sheet.content.addView(row, new LinearLayout.LayoutParams(-1, -2));
 }

 private void stopTurn() {
   if (thread.isEmpty()) {
     notice("请先选择会话");
     return;
   }
   try { call("turn.stop", new JSONObject().put("threadId", thread)); }
   catch (JSONException ignored) {}
 }

 private enum HistoryTone { USER_CARD, ASSISTANT_CARD, USER_TEXT, USER_META, ASSISTANT_LABEL, MUTED, ACCENT, ERROR }

 private void colorHistory(View view) {
   Object tone = view.getTag();
   if (view instanceof TextView) {
     TextView label = (TextView) view;
     label.setHighlightColor(palette.highlight);
     if (tone instanceof ReplyText) {
       ((ReplyText) tone).apply(this, label, new ReplyColors(
           palette.assistantBubble, palette.text, palette.accent, palette.secondaryAccent));
       return;
     }
     int color = tone == HistoryTone.USER_TEXT ? palette.userText
         : tone == HistoryTone.USER_META ? palette.userMeta
         : tone == HistoryTone.ASSISTANT_LABEL ? ReplyColors.readable(palette.accent, palette.assistantBubble)
         : tone == HistoryTone.MUTED ? palette.muted
         : tone == HistoryTone.ACCENT ? palette.accent
         : tone == HistoryTone.ERROR ? palette.error : palette.text;
     label.setTextColor(color);
     label.setLinkTextColor(tone == HistoryTone.USER_TEXT
         ? (palette.isObsidianMist ? palette.glow : palette.userText) : palette.accent);
   }
   if (tone == HistoryTone.USER_CARD || tone == HistoryTone.ASSISTANT_CARD) {
     boolean user = tone == HistoryTone.USER_CARD;
     view.setBackground(ChatSurfaceUi.bubble(this, palette, user));
   }
   if (view instanceof ViewGroup) {
     ViewGroup container = (ViewGroup) view;
     for (int i = 0; i < container.getChildCount(); i++) colorHistory(container.getChildAt(i));
   }
 }

 void js(String code){if(engine!=null)engine.evaluateJavascript(code,null);}
 void notice(String s){
   if(!s.contentEquals(status.getText()))status.setText(s);
   updateDeviceIndicator();
   updateWelcomeAction();
 }
 JSONArray inventory=new JSONArray();

 class Bridge {
   @JavascriptInterface public String identity(){return prefs.getString("identity","");}
   @JavascriptInterface public void saveIdentity(String s){prefs.edit().putString("identity",s).apply();}
   @JavascriptInterface public void emit(String s){runOnUiThread(()->event(s));}
   @JavascriptInterface public String imageChunk(String id, int offset){
     DiagnosticScreenshot shot = diagnosticScreenshot;
     return shot != null && shot.owns(id) ? shot.chunk(id, offset) : images.chunk(id,offset);
   }
 }

 void event(String raw) {
   try {
     JSONObject e=new JSONObject(raw);String type=e.optString("type");
     String eventOrigin = relayOrigin(e.optString("relayOrigin"));
     String configuredOrigin = relayOrigin(server);
     if (!eventOrigin.isEmpty() && !configuredOrigin.isEmpty() && !configuredOrigin.equals(eventOrigin)) return;
     if(type.equals("directResponse") || type.equals("directChanged")) { assistantChats.event(e); return; }
     if(type.equals("researchResponse") || type.equals("researchChanged")) { if(projectAlerts.event(e))return; taskCenter.event(e); researchRoom.event(e); return; }
     if(type.equals("phoneAgentResponse")) { localAgentRelay.event(e); return; }
     if(type.equals("taskInbox")) { taskInbox.receive(e); return; }
     if(type.equals("imageUploadProgress")){images.progress(e.optString("requestId"), e.optInt("percent"));return;}
     if(type.equals("status")){notice(e.optString("message"));return;}
     if(type.equals("teamRequired")&&isCurrentRelay(e)) {
       if(connectionBusy&&completeConnection!=null)completeConnection.run();
       assistantChats.forgetAccount();
       localAgentRelay.forgetAccount();
       invalidateRelay(); teamUsername="";authenticatedDraftOrigin="";bindComposerDraft();
       if(sessionDrawer!=null)sessionDrawer.dismiss();
       if(actionsSheet!=null)actionsSheet.dismiss();
       projectAlerts.clear();notifications.clear();notificationTarget=null;
       historyMessages=new ArrayList<>();historySignature="";historyLoaded=false;
       sessionPages=new SessionPages();thread="";conversationTitle="";conversationStream.clear();
       contextTokens=-1;contextWindow=0;
       draft.setText("");showNoConversation();
       showTeamLogin(e.optBoolean("setup"),e.optBoolean("setupPending"),e.getInt("connection"));return;
     }
     if(type.equals("teamError")&&isCurrentRelay(e)) {
       String error=e.optString("message");
       String detail="请检查连接后重试。";
       if(error.equals("invalid_credentials")||error.equals("authentication_failed"))detail="用户名或密码有误，或账号已停用。";
       if(error.equals("invalid_username"))detail="用户名应有 3–48 个字，只能包含字母、数字、点、下划线或横线。";
       if(error.equals("invalid_password"))detail="密码长度应为 12–256 个字符。";
       if(error.contains("limit"))detail="尝试次数过多，请稍后重试。";
       if(error.equals("team_already_configured"))detail="团队已完成设置，请重新连接并登录。";
       if(teamDialog!=null){teamDialog.setBusy(false,"");teamDialog.setError(detail);}else notice(detail);
       return;
     }
     if(type.equals("authenticated")) {
       taskInbox.authenticated(e.optString("teamAccountId"));
       assistantChats.authenticated(e.optString("teamAccountId"),e.optString("relayOrigin"));
       taskCenter.authenticated(e.optString("teamAccountId"),e.optString("relayOrigin"));
       researchRoom.authenticated(e.optString("teamAccountId"),e.optString("relayOrigin"));
       localAgentRelay.authenticated(e.optString("teamAccountId"),e.optString("relayOrigin"));
       if (localAgentUi != null) localAgentUi.onRelayStateChanged();
       teamUsername=e.optString("teamAccount");authenticatedDraftOrigin=relayOrigin(server);bindComposerDraft();dismissTeamDialog();
       phoneShellAccount = e.optString("teamAccountId", "");
       if (phoneShellAccount.isEmpty()) phoneShellAccount = teamUsername;
       relayAuthenticated=true;
       projectAlerts.authenticated(e.optString("teamAccountId"),e.optString("relayOrigin"));
       if (ready) restorePhoneShellConnection();
       android.util.Log.i("AIAnywhere","relay authenticated");
       if(connectionBusy&&completeConnection!=null)completeConnection.run();
       if(!ready&&!selectingDevice)notice("认证成功，请选择电脑");return;
     }
     if(type.equals("devices")) {
       inventory=e.optJSONArray("devices");
       relayAuthenticated=e.optBoolean("relayAuthenticated",relayAuthenticated);
       if(!relayAuthenticated){dismissDeviceSheet();return;}
       if(e.optBoolean("inventoryComplete")&&inventory!=null&&isCurrentRelay(e)) {
         java.util.Set<String> authorized=new java.util.HashSet<>();
         for(int i=0;i<inventory.length();i++){
           JSONObject item=inventory.optJSONObject(i);
           if(item!=null&&!item.optString("id").isEmpty())authorized.add(item.optString("id"));
         }
         notifications.retainAuthorizedDevices(e.optString("relayOrigin"),authorized);
         if(notificationTarget!=null&&!authorized.contains(notificationTarget.device))notificationTarget=null;
         String origin=e.optString("relayOrigin");
         if(!selectedDeviceId.isEmpty()&&authorized.contains(selectedDeviceId)){
           boolean online=deviceIsOnline(selectedDeviceId);
           if(origin.equals(lastPresenceRelay)&&selectedDeviceId.equals(lastPresenceDevice)&&lastPresenceOnline&&!online)
             notifications.publish(origin,selectedDeviceId,"",UUID.randomUUID().toString(),"offline");
           lastPresenceRelay=origin;lastPresenceDevice=selectedDeviceId;lastPresenceOnline=online;
         }else lastPresenceOnline=false;
       }
       if(tryNotificationTarget())return;
       if(!ready&&!selectingDevice&&e.optString("selectedDeviceId").isEmpty())restoreDevice();
       return;
     }
     if(type.equals("ready")) {
       if(!relayAuthenticated||!selectedDeviceId.equals(e.optString("deviceId")))return;
       ready=true;selectingDevice=false;historyRequestId="";
       restorePhoneShellConnection();
       taskInbox.beginSync();taskInbox.refresh();
       notice("已连接，正在同步会话…");
       call("connector.status",new JSONObject());
       refreshSessionCatalog();
       if(tryNotificationTarget())return;
       models.ensureSelected(thread);
       updateNotificationWatch();
       if(!thread.isEmpty()){readHistory(!historyLoaded);refreshApprovalStatus();}
       else showNoConversation();
       return;
     }
     if(type.equals("disconnected")||type.equals("error")) {
       if("relay".equals(e.optString("scope"))) {
         teamUsername="";authenticatedDraftOrigin="";bindComposerDraft();dismissTeamDialog();
         if(e.optInt("code")==4403&&isCurrentRelay(e)){assistantChats.forgetAccount();localAgentRelay.forgetAccount();projectAlerts.clear();notifications.clear();notificationTarget=null;}
         invalidateRelay();
         android.util.Log.i("AIAnywhere","relay unavailable code="+e.optInt("code")+" retrying="+e.optBoolean("retrying"));
       } else invalidateDeviceConnection();
       renderConversation(false);String message=connectionError(e);notice(message);
       if(connectionBusy&&!e.optBoolean("retrying")&&connectionDialog!=null&&connectionDialog.dialog.isShowing())finishConnectionError(message);
       return;
     }
     if(type.equals("requestFailed")) {
       failRequest(e.optString("requestId"),e.optString("message","请求未发出"),false);return;
     }
     if(!type.equals("frame"))return;
     JSONObject frame=e.getJSONObject("frame");String frameType=frame.optString("type");
     String id=frame.optString("requestId");
     if(frameType.equals("ack")){if("turn.start".equals(pending.get(id))){sends.acknowledge(id);if(thread.equals(requestThreads.get(id))&&selectedDeviceId.equals(requestDevices.get(id)))renderConversation(false);}return;}
     if(frameType.equals("event")){
       if(isCurrentRelay(e)&&!selectedDeviceId.isEmpty()&&selectedDeviceId.equals(e.optString("deviceId"))){
         String event=frame.optString("event");
         if(LocalShellUi.REQUEST.equals(event)||LocalShellUi.CANCEL.equals(event)){
           if(ready)phoneShell.handleRemoteEvent(event,frame.optJSONObject("payload"));
           return;
         }
         handleNotificationEvent(e.optString("relayOrigin"),frame);
         handleLiveEvent(frame);
       }
       return;
     }
     if(!frameType.equals("response"))return;
     String action=pending.remove(id),target=requestThreads.remove(id),device=requestDevices.remove(id);
     Integer requestGeneration=requestGenerations.remove(id);
     if(action==null)return;
     android.util.Log.i("AIAnywhere","response "+action+" ok="+frame.optBoolean("ok"));
     if(action.equals("attachment.upload") || action.equals("attachment.file.upload")) {
       if (diagnosticScreenshot != null && diagnosticScreenshot.owns(id)) {
         diagnosticScreenshot.uploaded(frame.optBoolean("ok"),frame.optJSONObject("data")); return;
       }
       images.uploaded(id,frame.optBoolean("ok"),frame.optJSONObject("data"),frame.optString("error"));return;
     }
     if(action.equals("attachment.read")) {
       if(selectedDeviceId.equals(device)&&thread.equals(target)&&requestGeneration!=null&&requestGeneration==generation)
         showImagePreview(frame.optBoolean("ok") ? frame.optJSONObject("data") : null);
       return;
     }
     if(action.startsWith("phone.shell.")) {
       if(selectedDeviceId.equals(device))phoneShell.handleResponse(id,frame.optBoolean("ok"));
       return;
     }
     if(action.equals(AccountUi.QUOTA_ACTION)) {
       if(selectedDeviceId.equals(device)) accounts.handleQuotaResponse(id,frame.optBoolean("ok"),frame.optJSONObject("data"),frame.optString("error"));
       return;
     }
     if(action.startsWith("account.")) {
       if(selectedDeviceId.equals(device)) {
         accounts.handleResponse(action,frame.optBoolean("ok"),frame.optJSONObject("data"),frame.optString("error"));
         if(action.equals("account.sessions.switch")&&frame.optBoolean("ok")) {
           sessionPages=new SessionPages();refreshSessionCatalog();
           models.select(thread,ready);
           if(!thread.isEmpty())scheduleHistory(0);
         }
       }
       return;
     }
     if(action.equals("connector.status")) {
       if(selectedDeviceId.equals(device)&&frame.optBoolean("ok")) {
         JSONObject statusData=frame.optJSONObject("data");
         if(statusData!=null)applyConnectorStatus(statusData);
       }
       return;
     }
     if (action.equals("desktop.projects.list")) {
       if (selectedDeviceId.equals(device) && id.equals(projectListRequest)) {
         JSONObject result = frame.optJSONObject("data");
         showDesktopProjects(result == null ? null : result.optJSONArray("projects"),
             frame.optBoolean("ok") ? "" : friendlyError(frame.optString("error", "读取项目失败")));
       }
       return;
     }
     if(action.equals("approval.respond")) {
       if(selectedDeviceId.equals(device)) {
         taskInbox.refresh();
         if (!thread.equals(target) || requestGeneration == null || requestGeneration != generation) return;
         if(frame.optBoolean("ok")) {
           JSONObject decision=frame.optJSONObject("data");
           if(activeApproval!=null)approvalResolved(decision);
           notice("已处理审批，正在继续执行…");
           scheduleHistory(200);
         } else {
           notice("审批提交失败："+frame.optString("error","请重试"));
         }
       }
       return;
     }
     if(action.equals("turn.start")) {
       String error=frame.optString("error","电脑未接受指令");
       boolean ok=frame.optBoolean("ok");
       JSONObject result=frame.optJSONObject("data");
       String acceptedTurn=result == null ? "" : result.optString("turnId", "");
       String resultThread = result == null ? "" : result.optString("threadId", "");
       if (ok && (resultThread.isEmpty() || (!id.equals(newSessionRequestId) && !resultThread.equals(target)))) {
         ok = false;
         error = "desktop_delivery_unknown";
       }
       boolean uncertain=images.ownsTurn(id) ? !frame.optBoolean("definitelyNotSent") : deliveryUncertain(error);
       images.turnResult(id,ok,uncertain, ok ? "" : uncertain ? error : sendError(error),
               !ok && !uncertain && ("legacy_session_busy".equals(error) || "thread_active_writer_conflict".equals(error)));
       if(id.equals(newSessionRequestId)) {
         newSessionRequestId="";
         String createdThreadId=ok&&frame.optJSONObject("data")!=null?frame.optJSONObject("data").optString("threadId",""):"";
         String pendingText=newSessionPendingText;newSessionPendingText="";
         if(ok&&!createdThreadId.isEmpty()) {
           adoptNewSession(createdThreadId,pendingText);
           if(!pendingText.isEmpty()){Set<String> emptyBaseline=new HashSet<>();sends.begin(id,device,createdThreadId,pendingText,emptyBaseline);sends.succeed(id,acceptedTurn);}
           renderConversation(true);notice("已创建会话，正在等待回复…");
           refreshSessionCatalog();scheduleHistory(250);
         } else {
           if (id.equals(computerDiagnosticRequest)) endComputerDiagnostic();
           if(selectedDeviceId.equals(device)) {
             showNoConversation();notice(sendError(error));
           }
         }
         return;
       }
       if(ok)sends.succeed(id,acceptedTurn);
       else if(uncertain)sends.uncertain(id,error);
       else sends.fail(id,error);
       if(!ok) {
         if (id.equals(computerDiagnosticRequest) && !uncertain) endComputerDiagnostic();
         restoreRejectedDraft(device,target,id);
       }
       attachmentDraftText.remove(id);sendDraftKeys.remove(id);
       if(selectedDeviceId.equals(device)&&thread.equals(target)) {
         if (!ok) sendButton.reject(id);
         renderConversation(false);
         notice(ok?"指令已送达，正在同步回复…":uncertain?"送达待核实，请先同步记录":sendError(error));
         scheduleHistory(150);
       }
       return;
     }
     if(action.equals("sessions.list")) {
       if(!selectedDeviceId.equals(device)||!sessionPages.isCurrent(id)||!sessionPages.scope.equals(sessionProjectPath))return;
       JSONObject page=frame.optJSONObject("data");
       if(page==null)page=frame.optJSONObject("result");
       boolean first=sessionPages.firstPage();
       if(frame.optBoolean("ok")&&page!=null)sessionPages.receive(page);
       else sessionPages.fail(friendlyError(frame.optString("error","无法加载会话列表，请重试。")));
       renderSessionRows(true);
       if(first&&sessionPages.error.isEmpty())updateNotificationWatch(true);
       return;
     }
     boolean historyRead=action.equals("session.read");
     if(historyRead){
       if(!id.equals(historyRequestId))return;
       historyRequestId="";
     }
     if(!selectedDeviceId.equals(device)||requestGeneration==null||requestGeneration!=generation)return;
     if(action.equals("session.turns.list")) {
       if(!thread.equals(target)||!id.equals(earlierSummary.requestId))return;
       JSONObject page=frame.optJSONObject("data");
       if(page==null)page=frame.optJSONObject("result");
       boolean ok=frame.optBoolean("ok")&&page!=null&&page.optJSONArray("turns")!=null;
       earlierSummary.finish(id,ok?page:null);
       renderConversation(false);
       if(!ok)notice(friendlyError(frame.optString("error","无法读取更早记录，请重试。")));
       return;
     }
     if(action.equals(ModelUi.READ)||action.equals(ModelUi.UPDATE)) {
       if(thread.equals(target))models.handle(id,frame.optBoolean("ok"),frame.optJSONObject("data"),frame.optString("error"));
       return;
     }
     if((historyRead||action.startsWith("session.permissions.")||action.equals("approval.pending"))&&!thread.equals(target))return;
     if(action.equals("approval.pending")) {
       JSONObject state=frame.optJSONObject("data");
       if(id.equals(approvalStatusRequest)&&selectedDeviceId.equals(device)&&requestGeneration!=null&&requestGeneration==generation
           &&frame.optBoolean("ok")&&state!=null&&!state.optBoolean("desktopStatusUnavailable")){
         JSONArray approvals=state.optJSONArray("approvals");
         JSONObject first=approvals!=null&&approvals.length()>0?approvals.optJSONObject(0):null;
         boolean actionable=first!=null&&first.optBoolean("actionable",true)&&!first.optString("approvalId").isEmpty();
         boolean external=state.optJSONObject("externalApproval")!=null||(first!=null&&!actionable);
         if(actionable) {
           activeApproval=first;
           showApprovalStatus(true,first);
           if(!first.optString("approvalId").equals(promptedApprovalId))openApprovalDialog(first);
         } else if(external) {
           activeApproval=null;dismissApprovalDialog();showApprovalStatus(true,null);
         } else {
           activeApproval=null;promptedApprovalId="";dismissApprovalDialog();showApprovalStatus(false,null);
         }
       }
       return;
     }
     if(!frame.optBoolean("ok")) {
       String error=frame.optString("error","请求失败");
       if(historyRead){if(!historyLoaded)showHistoryPlaceholder("会话暂未加载",friendlyError(error));scheduleHistory(HISTORY_RETRY_INTERVAL_MS);}
       notice(friendlyError(error));return;
     }
     Object data=frame.has("data")?frame.opt("data"):frame.opt("result");
     if(action.equals("session.read")) {
       if(!(data instanceof JSONObject)){if(!historyLoaded)showHistoryPlaceholder("会话暂未加载","服务器返回的记录格式不完整，请重试。");scheduleHistory(HISTORY_RETRY_INTERVAL_MS);return;}
       JSONObject document=(JSONObject)data;
       if(document.has("id")&&!thread.equals(document.optString("id"))){notice("会话返回不匹配，已忽略旧记录");scheduleHistory(HISTORY_RETRY_INTERVAL_MS);return;}
       currentManaged="appServer".equals(document.optString("executionRoute"));
       JSONObject latest = document.optJSONArray("turns") == null ? null : document.optJSONArray("turns").optJSONObject(0);
       if (latest != null && latest.has("status")) workingThread = activeThreadStatus(latest.optString("status")) ? thread : "";
       List<ConversationHistory.Message> rows=ConversationHistory.parse(document);
       boolean earlierChanged="codex".equals(agentId)&&!showFullProcess()&&earlierSummary.updateHead(document,rows);
       String signature=historyFingerprint(rows);
       boolean changed=!signature.equals(historySignature);
       historyMessages=rows;historySignature=signature;historyLoaded=true;
       conversationTitle=document.optString("title",conversationTitle);
       JSONObject usage=document.optJSONObject("contextUsage");
       contextTokens=usage!=null?usage.optLong("tokens",-1L):-1L;
       contextWindow=usage!=null?usage.optLong("contextWindow",0L):0L;
       if(ready&&!thread.isEmpty())models.ensureSelected(thread);
       updateConversationHeader();
       boolean confirmed = reconcileOutgoing();
       images.reconcile(rows);
       continueComputerDiagnostic(rows);
       if(changed||confirmed||forceHistoryBottom||earlierChanged){renderConversation(forceHistoryBottom);forceHistoryBottom=false;}
       android.util.Log.i("AIAnywhere","history rows="+rows.size()+" changed="+changed);
       if(!conversationStream.running) {
         int count=rows.size()+earlierSummary.rows.size();
         notice(count>0?"已同步 "+count+" 条消息 · 自动更新中":!earlierSummary.cursor.isEmpty()?"可读取更早记录":"会话暂无文字记录");
       }
       boolean trailing=historyDirty;historyDirty=false;
       if(trailing)scheduleHistory(200);else scheduleNextHistory();
     } else if(action.equals("session.permissions.read")&&data instanceof JSONObject) {
       permissionConfig=(JSONObject)data;showPermissions();
     } else if(action.equals("session.permissions.update")&&data instanceof JSONObject) {
       permissionConfig=(JSONObject)data;notice("权限已保存："+permissionName(permissionConfig.optString("mode")));
     }
   } catch(Exception error) {
     historyRequestId="";notice("会话同步失败，请点击刷新重试。");
     android.util.Log.w("AIAnywhere","Could not apply frame: "+error.getClass().getSimpleName());
     scheduleHistory(HISTORY_RETRY_INTERVAL_MS);
   }
 }

 String call(String action,JSONObject payload) { return call(action,payload,UUID.randomUUID().toString()); }

 String call(String action,JSONObject payload,String id) {
   if(!ready){notice("请先连接并选择电脑");return null;}
   pending.put(id,action);requestThreads.put(id,thread);
   requestDevices.put(id,selectedDeviceId);requestGenerations.put(id,generation);
   android.util.Log.i("AIAnywhere","request "+action);
   js("request("+JSONObject.quote(id)+","+JSONObject.quote(action)+","+payload.toString()+")");
   // Each step of a document upload already has its own secure-channel timeout.
   if (action.equals("attachment.file.upload")) return id;
   syncHandler.postDelayed(()->{
     if(pending.containsKey(id))failRequest(id,"请求尚未确认，请查看同步状态；不会自动重复发送。",true);
   },action.equals("session.read")?25000:60000);
   return id;
 }

 void addTool(LinearLayout row,String label,Runnable action){Button b=button(label,action);b.setMinWidth(0);b.setPadding(dp(3),dp(8),dp(3),dp(8));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(50),1);lp.setMargins(dp(3),dp(5),dp(3),dp(5));row.addView(b,lp);}

 void failRequest(String id,String message,boolean uncertain) {
   String action=pending.remove(id),target=requestThreads.remove(id),device=requestDevices.remove(id);
   requestGenerations.remove(id);if(action==null)return;
   if(action.equals("session.turns.list")){
     if(thread.equals(target)&&selectedDeviceId.equals(device)&&earlierSummary.finish(id,null)){renderConversation(false);notice(message);}
     return;
   }
   if(action.equals("sessions.list")) {
     if(selectedDeviceId.equals(device)&&sessionPages.isCurrent(id)){
       sessionPages.fail(message);renderSessionRows(true);
     }
     return;
   }
   if (action.equals("desktop.projects.list")) {
     if (selectedDeviceId.equals(device) && id.equals(projectListRequest)) showDesktopProjects(null, message);
     return;
   }
   if(action.equals("attachment.upload") || action.equals("attachment.file.upload")) {
     if (diagnosticScreenshot != null && diagnosticScreenshot.owns(id)) diagnosticScreenshot.uploaded(false, null);
     else images.uploadFailed(id,message);
     return;
   }
   if(action.equals("turn.start")) images.turnResult(id,false,uncertain,message,false);
   if(action.startsWith("phone.shell.")) {
     if(selectedDeviceId.equals(device))phoneShell.handleResponse(id,false);
     return;
   }
   if(action.equals(AccountUi.QUOTA_ACTION)) {
     if(selectedDeviceId.equals(device)) accounts.handleQuotaResponse(id,false,null,message);
     return;
   }
   if(action.startsWith("account.")) {
     if(selectedDeviceId.equals(device))accounts.handleResponse(action,false,null,"账号操作未确认，请刷新账号状态。");
     return;
   }
   if(action.equals(ModelUi.READ)||action.equals(ModelUi.UPDATE)) {
     if(selectedDeviceId.equals(device)&&thread.equals(target))models.handle(id,false,null,message);
     return;
   }
   if(action.equals("turn.start")) {
     if(id.equals(computerDiagnosticRequest) && !uncertain)endComputerDiagnostic();
     if(id.equals(newSessionRequestId)) {
       newSessionRequestId="";newSessionPendingText="";
       if(selectedDeviceId.equals(device)){showNoConversation();notice(message);}
       return;
     }
     if(uncertain)sends.uncertain(id,message);else sends.fail(id,message);
     if(!uncertain)restoreRejectedDraft(device,target,id);
     attachmentDraftText.remove(id);sendDraftKeys.remove(id);
     if(thread.equals(target)&&selectedDeviceId.equals(device)){renderConversation(false);notice(message);}
   } else if(id.equals(historyRequestId)) {
     historyRequestId="";
     if(thread.equals(target)&&selectedDeviceId.equals(device)) {
       if(!historyLoaded)showHistoryPlaceholder("记录加载失败",message);
       notice(message);scheduleHistory(HISTORY_RETRY_INTERVAL_MS);
     }
   } else if(selectedDeviceId.equals(device)&&thread.equals(target))notice(message);
 }

 void restoreDevice() {
   if(selectedDeviceId.isEmpty()||inventory==null){if(!ready)notice("认证成功，请选择电脑");return;}
   for(int i=0;i<inventory.length();i++) {
     JSONObject item=inventory.optJSONObject(i);
     String id=item==null?inventory.optString(i):item.optString("id");
     if(id.equals(selectedDeviceId)&&(item==null||item.optBoolean("online",true))) {
       selectingDevice=true;notice("正在恢复电脑连接…");js("selectDevice("+JSONObject.quote(id)+")");return;
     }
   }
   notice("所选电脑暂时离线，已有记录已保留");
 }

 void invalidateDeviceConnection() {
   endComputerDiagnostic();
   showApprovalStatus(false,null);activeApproval=null;promptedApprovalId="";dismissApprovalDialog();
   resetAgentStatus(); images.interrupted();
   ready=false;selectingDevice=false;generation++;
   workingThread=""; updateComposerWork();
   earlierSummary.clear();
   sessionPages.cancel();
   taskInbox.clear();
   if(sessionRefresh!=null)renderSessionRows(true);
   phoneShell.disconnect(false);
   if(accounts!=null)accounts.close();
   models.select("",false);
   cancelHistoryPoll();historyRequestId="";historyDirty=false;
   sends.disconnect(selectedDeviceId);pending.clear();sendDraftKeys.clear();attachmentDraftText.clear();requestThreads.clear();requestDevices.clear();requestGenerations.clear();
 }

 void invalidateRelay() {
   phoneShellAccount = "";
   assistantChats.disconnected();
   taskCenter.close();
   researchRoom.disconnected();
   localAgentRelay.disconnected();
   if (localAgentUi != null) localAgentUi.onRelayStateChanged();
   relayAuthenticated=false;inventory=new JSONArray();dismissDeviceSheet();invalidateDeviceConnection();
 }

 private void restorePhoneShellConnection() {
   String scope = phoneShellConnectionScope();
   if (!scope.isEmpty()) phoneShell.connected(scope);
 }

 String phoneShellConnectionScope() {
   if (!ready || !relayAuthenticated || authenticatedDraftOrigin.isEmpty() || selectedDeviceId.isEmpty()) return "";
   return new JSONArray().put(authenticatedDraftOrigin).put(phoneShellAccount).put(selectedDeviceId).toString();
 }

 String currentPhoneDiagnosticScope(String connection) {
   if (!foreground || !ready || !relayAuthenticated || thread.isEmpty()
       || !thread.equals(computerDiagnosticThread) || !connection.equals(phoneShellConnectionScope())) return "";
   return computerDiagnosticScope;
 }

 void dismissDeviceSheet() {
   if(deviceSheet!=null){Dialog previous=deviceSheet;deviceSheet=null;previous.dismiss();}
 }

 boolean deviceIsOnline(String id) {
   if(!relayAuthenticated||inventory==null)return false;
   for(int i=0;i<inventory.length();i++) {
     JSONObject item=inventory.optJSONObject(i);
     if(item==null){if(id.equals(inventory.optString(i)))return true;}
     else if(id.equals(item.optString("id")))return item.optBoolean("online",true);
   }
   return false;
 }

 String friendlyError(String error) {
   if(error.contains("desktop_projects_caller_required"))return "请先在电脑的 Codex 开始一次会话，再读取桌面项目。";
   if(error.contains("desktop_projects_unavailable"))return "暂时读不到桌面项目，请确认这台电脑已打开 Codex。";
   if(error.contains("workspace_outside_allowed_root"))return "当前项目目录尚未允许访问，请检查电脑连接器的工作目录配置。";
   if(error.contains("timeout"))return "读取超时，正在等待下一次同步。";
   if(error.contains("history_unavailable"))return "这段会话记录暂不可用，请确认电脑上的原始记录仍存在。";
   return "操作失败："+error;
 }

 void devices() {
   dismissDeviceSheet();
   DialogUi.Sheet sheet=popupUi.create("工作设备", "选择电脑", "选择一台在线电脑，继续你的工作。");
   deviceSheet=sheet.dialog;
   JSONArray devices=inventory==null?new JSONArray():inventory;
   if(devices.length()==0) {
     sheet.content.addView(popupUi.label(relayAuthenticated?"尚未发现在线设备\n请确认电脑连接器已启动。":"手机尚未连接中继\n请连接团队服务器。"));
     sheet.setSecondary("取消",sheet::dismiss);
     sheet.setPrimary("配置连接",()->{sheet.dismiss();connection();});
     sheet.show();return;
   }
   String[] ids=new String[devices.length()], labels=new String[devices.length()];
   boolean[] online=new boolean[devices.length()];
   int initial=-1;
   for(int i=0;i<devices.length();i++) {
     JSONObject item=devices.optJSONObject(i);
     ids[i]=item==null?devices.optString(i):item.optString("id");
     labels[i]=item==null?ids[i]:item.optString("label",ids[i]);
     online[i]=item==null||item.optBoolean("online",true);
     if(ids[i].equals(selectedDeviceId))initial=i;
   }
   final int[] selected={initial};
   LinearLayout cards=new LinearLayout(this);cards.setOrientation(1);sheet.content.addView(cards);
   final Runnable[] draw=new Runnable[1];
   draw[0]=()->{
     cards.removeAllViews();
     for(int i=0;i<ids.length;i++) {
       final int index=i;
       String detail=online[i]?"在线 · 可连接":"离线 · 请检查电脑连接器";
       if(ids[i].equals(selectedDeviceId)&&ready)detail="在线 · 当前连接";
       View card=popupUi.actionCard(labels[i],detail,selected[0]==i,()->{
         if(!online[index]){sheet.setError("这台电脑暂时离线，请稍后重试。");return;}
         selected[0]=index;sheet.setError("");draw[0].run();
       });
       card.setAlpha(online[i]?1f:.55f);cards.addView(card);
     }
     sheet.setPrimaryEnabled(selected[0]>=0&&online[selected[0]]);
   };
   sheet.setSecondary("取消",sheet::dismiss);
   sheet.setPrimary("连接设备",()->{
     int n=selected[0];if(n<0||!online[n])return;
     if(!deviceIsOnline(ids[n])){sheet.setError(relayAuthenticated?"这台电脑暂时离线，请稍后重试。":"手机尚未连接中继，请重新连接。");return;}
     notificationTarget=null;sheet.dismiss();
     if(!ready||!ids[n].equals(selectedDeviceId))selectComputer(ids[n],labels[n]);
   });
   draw[0].run();sheet.show();
 }

 void selectComputer(String id,String label) {
     endComputerDiagnostic();
     showApprovalStatus(false,null);activeApproval=null;promptedApprovalId="";dismissApprovalDialog();
     resetAgentStatus();
     phoneShell.disconnect(ready);
     saveComposerDraft();
     accounts.close();models.select("",false);sends.disconnect(selectedDeviceId);generation++;cancelHistoryPoll();historyRequestId="";historyDirty=false;
     selectedDeviceId=id;selectingDevice=true;
     prefs.edit().putString("selectedDevice",selectedDeviceId).putString("deviceName:"+selectedDeviceId,label).apply();
     historyMessages=new ArrayList<>();historySignature="";historyLoaded=false;conversationStream.clear();earlierSummary.clear();
     sessionPages=new SessionPages();permissionConfig=null;ready=false;thread=prefs.getString("thread:"+selectedDeviceId,"");conversationTitle=prefs.getString("title:"+selectedDeviceId,"");
     renderSessionRows(false);
     contextTokens=-1;contextWindow=0;
     taskInbox.clear();
     bindComposerDraft();pending.clear();sendDraftKeys.clear();attachmentDraftText.clear();requestThreads.clear();requestDevices.clear();requestGenerations.clear();
     if(thread.isEmpty())showNoConversation();
     else showHistoryPlaceholder("等待连接电脑", "连接后将读取这台电脑上最近打开的会话。");
     notice("正在连接 "+label+"…");
     js("selectDevice("+JSONObject.quote(id)+")");
 }

 void notificationSettings(){
   boolean enabled=notifications.isEnabled();
   DialogUi.Sheet sheet=popupUi.create("系统提醒","任务通知","任务完成、失败、需要你操作或电脑离线时提醒。");
   sheet.content.addView(text(notifications.statusText(),14));
   projectAlerts.options(sheet);
   sheet.setSecondary("系统设置",()->{sheet.dismiss();notifications.openSystemSettings();});
   sheet.setPrimary(enabled?"关闭通知":"开启通知",()->{notifications.setEnabled(!enabled);projectAlerts.sync();updateNotificationWatch();sheet.dismiss();});
   sheet.show();
 }

 void updateNotificationWatch(){
   updateNotificationWatch(false);
 }

 void updateNotificationWatch(boolean refresh){
   if(!ready||!engineLoaded)return;
   js("if (typeof watchTaskNotifications === 'function') watchTaskNotifications("+JSONObject.quote(notifications.canNotify()?thread:"")+","+refresh+")");
 }

 void showApprovalStatus(boolean waiting,JSONObject approval){
   if(!waiting){approvalStatus.setText("");approvalStatus.setVisibility(View.GONE);return;}
   if(approval!=null&&!approval.optString("approvalId").isEmpty()){
     String summary=approval.optString("summary","").trim();
     approvalStatus.setText(summary.isEmpty()?"有待处理审批，点击处理":"待审批（点此处理）："+summary);
   } else {
     approvalStatus.setText("这段会话仍有待处理请求，请到电脑或 Web 查看。");
   }
   approvalStatus.setVisibility(View.VISIBLE);
 }

 void approvalResolved(JSONObject payload) {
   String resolvedId=payload==null?"":payload.optString("approvalId");
   if(activeApproval!=null&&!resolvedId.isEmpty()&&!resolvedId.equals(activeApproval.optString("approvalId")))return;
   approvalStatusRequest="";
   activeApproval=null;promptedApprovalId="";dismissApprovalDialog();showApprovalStatus(false,null);
   // Another client can resolve the first request while others in this thread are still pending.
   refreshApprovalStatus();
 }

 void refreshApprovalStatus(){
   if(!ready||!foreground||thread.isEmpty())return;
   try{approvalStatusRequest=call("approval.pending",new JSONObject().put("threadId",thread));}
   catch(JSONException ignored){}
 }

 boolean isCurrentRelay(JSONObject event){
   String origin=relayOrigin(server);
   return !origin.isEmpty()&&origin.equals(relayOrigin(event.optString("relayOrigin")));
 }

 String relayOrigin(String address){
   try {
     java.net.URI uri=java.net.URI.create(address);
     if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null)return "";
     int port=uri.getPort();
     return "https://"+uri.getHost().toLowerCase(java.util.Locale.ROOT)+(port==-1||port==443?"":":"+port);
   }catch(IllegalArgumentException ignored){return "";}
 }

 boolean tryNotificationTarget(){
   TaskNotifications.Target target=notificationTarget;
   if(target==null)return false;
   String origin=relayOrigin(server);
   if(origin.isEmpty()||!origin.equals(relayOrigin(target.relay))){notificationTarget=null;return false;}
   if(!relayAuthenticated)return false;
   if(target.thread.isEmpty()&&inventory!=null&&inventory.length()>0){
     notificationTarget=null;devices();return false;
   }
   if(!deviceIsOnline(target.device))return false;
   if(!target.device.equals(selectedDeviceId)||(!ready&&!selectingDevice)) {
     dismissDeviceSheet();selectComputer(target.device,prefs.getString("deviceName:"+target.device,"电脑"));return true;
   }
   if(!ready)return true;
   notificationTarget=null;
   openTaskConversation(target.thread, "任务会话");
   return true;
 }

 void openTaskConversation(String threadId,String fallbackTitle){
   if(sessionDrawer!=null&&sessionDrawer.isShowing())sessionDrawer.dismiss();
   promptedApprovalId="";
   if(threadId.equals(thread)){models.ensureSelected(thread);updateNotificationWatch();readHistory(true);refreshApprovalStatus();return;}
   JSONObject selected=null;
   for(int i=0;i<sessionPages.rows.length();i++){
     JSONObject item=sessionPages.rows.optJSONObject(i);
     if(item!=null&&threadId.equals(item.optString("id"))){selected=item;break;}
   }
   if(selected==null){selected=new JSONObject();try{selected.put("id",threadId);selected.put("title",fallbackTitle);}catch(JSONException ignored){return;}}
   openConversation(selected);
 }

 void handleNotificationEvent(String relay,JSONObject frame){
   if(!ready||selectedDeviceId.isEmpty())return;
   JSONObject payload=frame.optJSONObject("payload");if(payload==null)return;
   String event=frame.optString("event"), target=payload.optString("threadId"), id="", kind="";
   if(event.equals("task.notification")){id=payload.optString("eventId");kind=payload.optString("kind");}
   else if(event.equals("turn.ended")) {String reason=payload.optString("reason"), turn=payload.optString("turnId");if(!turn.isEmpty()&&(reason.equals("completed")||reason.equals("failed"))){kind=reason;id="turn:"+turn;}}
   else if(event.equals("approval.requested")){String key=payload.optString("approvalId");if(!key.isEmpty()){kind="approval";id="approval:"+payload.optString("turnId")+":"+key;}}
   else if(event.equals("turn.questions")){String key=payload.optString("itemId");if(!key.isEmpty()){kind="input";id="input:"+key;}}
   if(!target.isEmpty()&&!id.isEmpty()&&!kind.isEmpty())notifications.publish(relay,selectedDeviceId,target,id,kind,agentLabel);
 }

 @Override protected void onNewIntent(Intent intent){
   super.onNewIntent(intent);setIntent(intent);
   projectAlerts.receive(intent);
   openAgentIntent(intent);
   TaskNotifications.Target target=notifications.readTarget(intent);
   if(target!=null){notificationTarget=target;tryNotificationTarget();}
 }

 @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
   super.onRequestPermissionsResult(request,permissions,results);
   if (workspaces != null && workspaces.checkins.onRequestPermissionsResult(request))return;
   if (workspaces != null && workspaces.phone.permission(request,results)) return;
   if (localAgentUi != null && localAgentUi.onRequestPermissionsResult(request, permissions, results)) return;
   if(request==LocalAgentReminderUi.NOTIFICATION_REQUEST && !isFinishing()){new LocalAgentReminderUi(this).open();return;}
   if(notifications.onPermissionResult(request,results)){projectAlerts.sync();updateNotificationWatch();}
 }

 private void refreshSessionCatalog() {
   requestSessionPage(false);
 }

 private void requestSessionPage(boolean more) {
   boolean changedProject = !sessionPages.scope.equals(sessionProjectPath);
   String id = UUID.randomUUID().toString();
   try {
     JSONObject payload = sessionPages.begin(id, sessionProjectPath, more);
     if (payload == null) return;
     if (!ready || call("sessions.list", payload, id) == null) sessionPages.cancel();
   } catch (JSONException e) {
     sessionPages.fail("无法请求会话列表，请重试。");
   }
   renderSessionRows(!changedProject);
 }

 void openSessions() {
   endComputerDiagnostic();
   if (sessionDrawer != null && sessionDrawer.isShowing()) return;
   Dialog drawer = new Dialog(this);
   sessionDrawer = drawer;
   drawer.requestWindowFeature(Window.FEATURE_NO_TITLE);
   drawer.setCanceledOnTouchOutside(true);

   LinearLayout panel = new LinearLayout(this);
   panel.setOrientation(LinearLayout.VERTICAL);
   panel.setPaddingRelative(dp(16), dp(12), dp(16), dp(12));
   if (Build.VERSION.SDK_INT >= 30) {
     panel.setOnApplyWindowInsetsListener((view, insets) -> {
       android.graphics.Insets pad = insets.getInsets(
           android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.displayCutout());
       view.setPaddingRelative(dp(16) + pad.left, dp(12) + pad.top, dp(16) + pad.right, dp(12) + pad.bottom);
       return android.view.WindowInsets.CONSUMED;
     });
   }
   boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
   int corner = dp(DesignTokens.RADIUS_PANEL_HERO);
   android.graphics.drawable.GradientDrawable panelSurface =
       DesignTokens.sheetSurface(palette, 0, dp(DesignTokens.STROKE_RIM_DP));
   panelSurface.setCornerRadii(rtl
       ? new float[]{corner, corner, 0, 0, 0, 0, corner, corner}
       : new float[]{0, 0, corner, corner, corner, corner, 0, 0});
   FrostedSurface.attach(drawer.getWindow(), panel, panelSurface);
   panel.setFocusableInTouchMode(true);

   LinearLayout heading = new LinearLayout(this);
   heading.setGravity(Gravity.CENTER_VERTICAL);
   TextView label = text("会话", 22);
   label.setPadding(0, 0, dp(8), 0);
   label.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
   label.setTextIsSelectable(false);
   if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
   heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
   sessionRefresh = button("刷新", () -> {
     if (ready) refreshSessionCatalog();
     else renderSessionRows(true);
   });
   sessionRefresh.setContentDescription("刷新会话列表");
   LinearLayout.LayoutParams refreshLayout = new LinearLayout.LayoutParams(-2, -2);
   refreshLayout.setMarginEnd(dp(6));
   heading.addView(sessionRefresh, refreshLayout);
   Button newSessionBtn = button("新建", () -> {
     if (!ready) { notice("请先连接电脑"); return; }
     String project = sessionProjectPath;
     drawer.dismiss();
     openNewSessionDialog(project);
   });
   newSessionBtn.setContentDescription("新建会话");
   LinearLayout.LayoutParams newLayout = new LinearLayout.LayoutParams(-2, -2);
   newLayout.setMarginEnd(dp(6));
   heading.addView(newSessionBtn, newLayout);
   Button close = button("×", drawer::dismiss);
   close.setTextSize(23);
   close.setPadding(0, 0, 0, 0);
   close.setContentDescription("关闭会话列表");
   heading.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
   LinearLayout.LayoutParams headingLayout = new LinearLayout.LayoutParams(-1, -2);
   headingLayout.bottomMargin = dp(10);
   panel.addView(heading, headingLayout);

   projectFilter = button("", this::openDesktopProjects);
   projectFilter.setSingleLine(true);
   projectFilter.setEllipsize(android.text.TextUtils.TruncateAt.END);
   LinearLayout.LayoutParams filterLayout = new LinearLayout.LayoutParams(-1, -2);
   filterLayout.bottomMargin = dp(8);
   panel.addView(projectFilter, filterLayout);
   updateProjectFilter();

   FrameLayout searchRow = new FrameLayout(this);
   EditText search = popupUi.field("搜索会话", "", false);
   sessionSearch = search;
   search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
   search.setSingleLine(true);
   search.setPaddingRelative(dp(14), dp(11), dp(48), dp(11));
   searchRow.addView(search, new FrameLayout.LayoutParams(-1, -2));
   Button clearSearch = button("×", () -> {
     search.requestFocus();
     search.setText("");
   });
   clearSearch.setContentDescription("清除会话搜索");
   clearSearch.setTextSize(20);
   clearSearch.setPadding(0, 0, 0, 0);
   clearSearch.setVisibility(View.GONE);
   clearSearch.setBackground(new android.graphics.drawable.RippleDrawable(
       android.content.res.ColorStateList.valueOf(palette.ripple), null,
       surface(android.graphics.Color.WHITE, 12)));
   FrameLayout.LayoutParams clearLayout = new FrameLayout.LayoutParams(dp(48), dp(48),
       Gravity.END | Gravity.CENTER_VERTICAL);
   searchRow.addView(clearSearch, clearLayout);
   LinearLayout.LayoutParams searchLayout = new LinearLayout.LayoutParams(-1, -2);
   searchLayout.bottomMargin = dp(8);
   panel.addView(searchRow, searchLayout);
   search.addTextChangedListener(new android.text.TextWatcher() {
     public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
     public void onTextChanged(CharSequence value, int start, int before, int count) {
       clearSearch.setVisibility(value.length() == 0 ? View.GONE : View.VISIBLE);
       renderSessionRows(false);
     }
     public void afterTextChanged(android.text.Editable value) {}
   });

   sessionList = new ScrollView(this);
   sessionRows = new LinearLayout(this);
   sessionRows.setOrientation(LinearLayout.VERTICAL);
   sessionList.addView(sessionRows, new ScrollView.LayoutParams(-1, -2));
   panel.addView(sessionList, new LinearLayout.LayoutParams(-1, 0, 1));

   drawer.setContentView(panel);
   panel.requestFocus();
   drawer.setOnDismissListener(ignored -> {
     panel.animate().cancel();
     if (sessionDrawer != drawer) return;
     if (projectPicker != null) projectPicker.dismiss();
     projectPicker = null;
     projectListRequest = "";
     projectFilter = null;
     sessionDrawer = null;
     sessionSearch = null;
     sessionList = null;
     sessionRows = null;
     sessionRefresh = null;
   });
   Window window = drawer.getWindow();
   if (window != null) {
     window.setBackgroundDrawableResource(android.R.color.transparent);
     window.setGravity(Gravity.START | Gravity.TOP);
     window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
     window.setDimAmount(.46f);
     window.setWindowAnimations(0);
     window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
         | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
   }
   drawer.show();
   if (window != null) {
     int width = getResources().getDisplayMetrics().widthPixels;
     window.setLayout(Math.min(dp(384), Math.max(1, width - dp(40))), -1);
     if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
       panel.setTranslationX(rtl ? dp(18) : -dp(18));
       panel.animate().translationX(0).setDuration(260)
           .setInterpolator(new android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f)).start();
     }
   }
   renderSessionRows(false);
   if (ready) refreshSessionCatalog();
 }

 private void renderSessionRows(boolean keepScroll) {
   Dialog drawer = sessionDrawer;
   ScrollView list = sessionList;
   if (drawer == null || list == null || sessionRows == null || sessionSearch == null) return;
   String query = sessionSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
   int oldScroll = keepScroll ? list.getScrollY() : 0;
   sessionRefresh.setEnabled(ready);
   sessionRefresh.setAlpha(ready ? 1f : .45f);
   sessionRows.removeAllViews();
   for (int i = 0; i < sessionPages.rows.length(); i++) {
     JSONObject item = sessionPages.rows.optJSONObject(i);
     if (item == null) continue;
     String id = item.optString("id");
     if (id.isEmpty()) continue;
     String name = item.optString("name").trim();
     if (name.isEmpty()) name = item.optString("title").trim();
     if (name.isEmpty()) name = id;
     String directory = item.optString("cwd").trim();
     if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)
         && !directory.toLowerCase(Locale.ROOT).contains(query)
         && !id.toLowerCase(Locale.ROOT).contains(query)) continue;
     sessionRows.addView(sessionRow(name, sessionWorkspaceName(directory), id.equals(thread), () -> {
       openConversation(item);
       drawer.dismiss();
     }));
   }
   if (sessionRows.getChildCount() == 0) {
     String message = !ready ? "连接电脑后显示会话" : sessionPages.loading() ? "正在加载会话…"
         : query.isEmpty() ? (sessionProjectPath.isEmpty() ? "暂无会话" : "该项目暂无会话，可点「新建」开始")
         : sessionPages.nextCursor.isEmpty() ? "未找到匹配会话" : "已加载的会话中没有匹配项";
     TextView empty = text(message, 14);
     empty.setTextColor(palette.muted);
     empty.setTextIsSelectable(false);
     empty.setGravity(Gravity.CENTER_HORIZONTAL);
     empty.setPadding(dp(8), dp(24), dp(8), dp(12));
     sessionRows.addView(empty);
   }
   if (!sessionPages.error.isEmpty()) sessionRows.addView(popupUi.label(sessionPages.error));
   if (!sessionPages.nextCursor.isEmpty() && ready) {
     String label = sessionPages.loading() ? "正在加载会话…"
         : query.isEmpty() ? "加载更多会话" : "加载更多会话，继续搜索";
     Button more = button(label, () -> requestSessionPage(true));
     more.setEnabled(!sessionPages.loading());
     sessionRows.addView(more);
   }
   list.post(() -> {
     if (sessionList == list && sessionSearch.getText().toString().trim().toLowerCase(Locale.ROOT).equals(query)) {
       list.scrollTo(0, oldScroll);
     }
   });
 }

 private String sessionWorkspaceName(String directory) {
   String path = directory.replace('\\', '/');
   int end = path.length();
   while (end > 1 && path.charAt(end - 1) == '/') end--;
   int separator = path.lastIndexOf('/', end - 1);
   return separator + 1 < end ? path.substring(separator + 1, end) : path;
 }

 private View sessionRow(String title, String workspace, boolean selected, Runnable open) {
   LinearLayout row = new LinearLayout(this);
   row.setGravity(Gravity.CENTER_VERTICAL);
   row.setPaddingRelative(dp(14), dp(10), dp(14), dp(10));
   row.setMinimumHeight(dp(54));
   row.setFocusable(true);
   row.setSelected(selected);
   row.setBackground(ChatSurfaceUi.ripple(this, palette,
       selected ? palette.well : palette.panelSurface,
       selected ? palette.glowRim : palette.divider,
       DesignTokens.RADIUS_ICON_TILE));
   DesignTokens.attachPressScale(row);
   row.setOnClickListener(ignored -> open.run());
   row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
     @Override public void onInitializeAccessibilityNodeInfo(View host,
         android.view.accessibility.AccessibilityNodeInfo info) {
       super.onInitializeAccessibilityNodeInfo(host, info);
       info.setClassName(Button.class.getName());
     }
   });

   LinearLayout labels = new LinearLayout(this);
   labels.setOrientation(LinearLayout.VERTICAL);
   labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
   TextView name = text(title, 15);
   name.setTextIsSelectable(false);
   name.setPadding(0, 0, 0, 0);
   name.setMaxLines(2);
   name.setEllipsize(android.text.TextUtils.TruncateAt.END);
   if (selected) name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
   labels.addView(name, new LinearLayout.LayoutParams(-1, -2));
   boolean showWorkspace = !workspace.isEmpty() && !workspace.equalsIgnoreCase(title);
   if (showWorkspace) {
     TextView detail = text(workspace, 12);
     detail.setTextIsSelectable(false);
     detail.setTextColor(selected ? palette.selectedMuted : palette.muted);
     detail.setPadding(0, dp(3), 0, 0);
     detail.setSingleLine();
     detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
     labels.addView(detail, new LinearLayout.LayoutParams(-1, -2));
   }
   row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
   if (selected) {
     TextView mark = text("✓", 13);
     mark.setTextIsSelectable(false);
     mark.setTextColor(palette.primaryCtaInk);
     mark.setGravity(Gravity.CENTER);
     mark.setPadding(0, 0, 0, 0);
     mark.setBackground(ChatSurfaceUi.rounded(this, palette.primaryCtaFill, android.graphics.Color.TRANSPARENT, DesignTokens.RADIUS_PILL));
     mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
     LinearLayout.LayoutParams markLayout = new LinearLayout.LayoutParams(dp(22), dp(22));
     markLayout.setMarginStart(dp(10));
     row.addView(mark, markLayout);
   }
   row.setContentDescription(title + (showWorkspace ? "，工作目录 " + workspace : ""));
   LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
   layout.bottomMargin = dp(5);
   row.setLayoutParams(layout);
   return row;
 }

 String permissionName(String mode){return "full".equals(mode)?("antigravity".equals(agentId)?"Turbo":"完全访问"):"auto".equals(mode)?"自动审核":"ask".equals(mode)?"需要审批":"自定义权限";}
 void readPermissions(){if(thread.isEmpty()){notice("请先在侧边栏选择会话");return;}try{notice("正在读取当前会话权限…");call("session.permissions.read",new JSONObject().put("threadId",thread));}catch(Exception ex){notice("权限读取失败");}}

 void showPermissions() {
   final String target=thread;final JSONObject config=permissionConfig;
   if(config==null)return;
   DialogUi.Sheet sheet=popupUi.create("会话设置", "执行权限", "当前："+permissionName(config.optString("mode"))+" · 仅应用于这个会话");
   if(!config.optBoolean("editable")) {
     sheet.content.addView(popupUi.label("当前会话暂时无法修改权限。请在任务结束后重试，或在电脑端调整。"));
     sheet.setPrimary("知道了",sheet::dismiss);sheet.show();return;
   }
   String[] modes=(config.optBoolean("allowFullAccess")||connectorAllowFullAccess)?new String[]{"ask","auto","full"}:new String[]{"ask","auto"};
   String[] details={"需要授权时由你确认，再继续执行。", "由 " + agentLabel + " 自动审核权限请求。", "允许在电脑用户权限范围内执行命令和访问文件。"};
   int initial=-1;
   for(int i=0;i<modes.length;i++)if(modes[i].equals(config.optString("mode")))initial=i;
   final int[] selected={initial};
   LinearLayout cards=new LinearLayout(this);cards.setOrientation(1);sheet.content.addView(cards);
   final Runnable[] draw=new Runnable[1];
   draw[0]=()->{
     cards.removeAllViews();
     for(int i=0;i<modes.length;i++) {
       final int n=i;
       cards.addView(popupUi.actionCard(permissionName(modes[i]),details[i],selected[0]==i,()->{selected[0]=n;draw[0].run();}));
     }
     sheet.setPrimaryEnabled(selected[0]>=0);
   };
   if(!config.optBoolean("allowFullAccess"))sheet.content.addView(popupUi.label("此电脑尚未开放完全访问。"));
   sheet.setSecondary("取消",sheet::dismiss);
   sheet.setPrimary("保存权限",()->{
     if(!thread.equals(target)){sheet.setError("当前会话已切换，请重新打开权限设置。");return;}
     if(!ready){sheet.setError("电脑连接已断开，请重新连接后再保存。");return;}
     if(selected[0]<0)return;
     String mode=modes[selected[0]];
     if(mode.equals(config.optString("mode"))){sheet.dismiss();return;}
     Runnable save=()->{
       if(!thread.equals(target))return;
       if(!ready){sheet.setError("电脑连接已断开，请重新连接后再保存。");return;}
       try {
         JSONObject payload=new JSONObject().put("threadId",target).put("mode",mode);
         if(config.has("settingsToken"))payload.put("settingsToken",config.get("settingsToken"));
         sheet.dismiss();call("session.permissions.update",payload);notice("正在保存权限…");
       } catch(Exception ex){sheet.setError("无法保存权限，请重试。");}
     };
     if("full".equals(mode)) {
       DialogUi.Sheet confirm=popupUi.create("权限确认", "启用完全访问？", "此设置仅应用于当前会话。");
       confirm.content.addView(popupUi.label(agentLabel + " 将能在当前电脑用户的权限范围内执行命令和访问文件。"));
       confirm.setSecondary("返回",confirm::dismiss);
       confirm.setPrimary("确认启用",()->{confirm.dismiss();save.run();});confirm.show();
     } else save.run();
   });
   draw[0].run();sheet.show();
 }


 void openConversation(JSONObject item) {
   endComputerDiagnostic();
   showApprovalStatus(false,null);activeApproval=null;promptedApprovalId="";dismissApprovalDialog();
   saveComposerDraft();
   generation++;thread=item.optString("id");conversationTitle=item.optString("title",item.optString("name","会话"));
   currentManaged="appServer".equals(item.optString("executionRoute"));
   workingThread = activeThreadStatus(item.optString("status")) ? thread : "";
   contextTokens=-1;contextWindow=0;
   models.select(thread,ready);
   prefs.edit().putString("thread:"+selectedDeviceId,thread).putString("title:"+selectedDeviceId,conversationTitle).apply();
   historyRequestId="";historyDirty=false;historyLoaded=false;historySignature="";
   bindComposerDraft();
   historyMessages=new ArrayList<>();conversationStream.clear();earlierSummary.clear();
   cancelHistoryPoll();forceHistoryBottom=true;
   updateNotificationWatch();
   showHistoryPlaceholder("正在加载会话…","正在从电脑读取最新记录");readHistory(true);
   refreshApprovalStatus();
 }

 String composerScope() {
   if(authenticatedDraftOrigin.isEmpty()||!authenticatedDraftOrigin.equals(relayOrigin(server))
       ||selectedDeviceId.isEmpty()||thread.isEmpty())return "";
   return new JSONArray().put(authenticatedDraftOrigin).put(teamUsername).put(selectedDeviceId).put(thread).toString();
 }

 private void saveComposerDraft() {
   if(draft!=null&&!activeDraftKey.isEmpty())prefs.edit().putString(activeDraftKey,draft.getText().toString()).apply();
 }

 private void bindComposerDraft() {
   if(draft==null)return;
   String scope=composerScope();
   String next=scope.isEmpty()?"":"draft:v2:"+scope;
   if(!next.equals(activeDraftKey)) {
     if(sendButton!=null)sendButton.clear();
     saveComposerDraft();activeDraftKey=next;
     // Legacy device/thread-only drafts have no account or relay attribution.
     draft.setText(next.isEmpty()?"":prefs.getString(next,""));
   }
   if(images!=null)images.bind();
 }

 private void restoreRejectedDraft(String device,String target,String id) {
   String key=sendDraftKeys.get(id);
   if(key==null||key.isEmpty())return;
   boolean current=key.equals(activeDraftKey);
   String existing=current?draft.getText().toString():prefs.getString(key,"");
   if(!existing.isEmpty())return;
   for(SendLedger.Entry entry:sends.entries(device,target)) {
     if(entry.id.equals(id)&&SendLedger.FAILED.equals(entry.state)) {
       String original = attachmentDraftText.containsKey(id) ? attachmentDraftText.get(id) : ChatDiagnosticSession.visibleText(entry.text);
       prefs.edit().putString(key,original).apply();
       if(current)draft.setText(original);
       return;
     }
   }
 }

 void refresh() {
   if(thread.isEmpty()){refreshSessionCatalog();return;}
   readHistory(false);
 }

 void readHistory(boolean initial) {
   if(!ready||thread.isEmpty()||!foreground)return;
   if(!historyRequestId.isEmpty()&&pending.containsKey(historyRequestId)){historyDirty=true;return;}
   cancelHistoryPoll();historyReadStartedAt=SystemClock.uptimeMillis();historyDirty=false;
   try {
     if(initial&&!historyLoaded)showHistoryPlaceholder("正在加载会话…","正在从电脑读取最新记录");
     JSONObject query=new JSONObject().put("threadId",thread);
     if("codex".equals(agentId))query.put("itemsView",showFullProcess()?"full":"summary");
     historyRequestId=call("session.read",query);
     if(historyRequestId==null)historyRequestId="";
   }catch(Exception error){notice("无法请求会话记录，请重试。");scheduleHistory(HISTORY_RETRY_INTERVAL_MS);}
 }

 void cancelHistoryPoll() {
   syncHandler.removeCallbacks(historyPoll);historyPollAt=0;
 }

 private void readEarlierSummary() {
   if(!ready||thread.isEmpty()||!"codex".equals(agentId)||showFullProcess())return;
   String id=UUID.randomUUID().toString();
   if(!earlierSummary.begin(id))return;
   try {
     call("session.turns.list",new JSONObject().put("threadId",thread).put("mode","conversation")
         .put("itemsView","summary").put("cursor",earlierSummary.cursor),id);
   }catch(JSONException error){earlierSummary.finish(id,null);notice("无法请求更早记录，请重试。");}
   renderConversation(false);
 }

 void scheduleNextHistory() {
   // Keep the normal cadence while leaving a gap after unusually slow reads.
   long elapsed=SystemClock.uptimeMillis()-historyReadStartedAt;
   scheduleHistory(Math.max(200,HISTORY_SYNC_INTERVAL_MS-elapsed));
 }

 void scheduleHistory(long delay) {
   if(!foreground||!ready||thread.isEmpty())return;
   long due=SystemClock.uptimeMillis()+delay;
   if(historyPollAt!=0&&historyPollAt<=due)return;
   cancelHistoryPoll();historyPollAt=due;syncHandler.postAtTime(historyPoll,due);
 }

 void handleLiveEvent(JSONObject frame) {
   JSONObject payload=frame.optJSONObject("payload");
   String target=payload==null?"":payload.optString("threadId");
   String event=frame.optString("event");
   if (event.equals("turn.started") && payload != null) {
     sends.started(frame.optString("requestId"), selectedDeviceId, target, payload.optString("turnId"));
   }
   if(event.equals("turn.started")&&payload!=null&&thread.isEmpty()&&!newSessionRequestId.isEmpty()&&newSessionRequestId.equals(frame.optString("requestId"))) {
     if(!target.isEmpty())adoptNewSession(target,newSessionPendingText);
   }
   if(!target.isEmpty()&&!target.equals(thread))return;
   if (!thread.isEmpty() && thread.equals(target)) {
     if ("turn.started".equals(event) || "turn.delta".equals(event) || "turn.reasoning".equals(event)) workingThread = thread;
     else if ("turn.ended".equals(event) || "turn.error".equals(event) || "turn.final".equals(event)) workingThread = "";
     else if ("desktop.state".equals(event) && payload.has("status")) workingThread = activeThreadStatus(payload.optString("status")) ? thread : "";
     updateComposerWork();
   }
   if(thread.isEmpty())return;
   if(event.equals("approval.requested")&&payload!=null) {
     String approvalId=payload.optString("approvalId");
     if(!approvalId.isEmpty()&&(activeApproval==null||approvalId.equals(activeApproval.optString("approvalId")))){
       approvalStatusRequest="";
       try {
         JSONObject item=new JSONObject().put("approvalId",approvalId).put("threadId",target.isEmpty()?thread:target)
             .put("kind",payload.optString("kind","action")).put("summary",payload.optString("summary","")).put("actionable",true);
         activeApproval=item;showApprovalStatus(true,item);
         if(!approvalId.equals(promptedApprovalId))openApprovalDialog(item);
       } catch(JSONException ignored){}
     }
   } else if(event.equals("approval.resolved")) {
     approvalResolved(payload);
   } else if((event.equals("task.notification")&&payload!=null&&"approval".equals(payload.optString("kind")))
      ||(event.equals("desktop.state")&&approvalStatus.getVisibility()==View.VISIBLE))refreshApprovalStatus();
   if(conversationStream.update(event,payload,"codex".equals(agentId))) {
     renderConversation(false);
     if(conversationStream.running)notice(agentLabel+(event.equals("turn.reasoning")?" 正在思考…":" 正在回复…"));
   }
   // Coalesce events without postponing an earlier sync.
   scheduleHistory(event.equals("turn.delta")||event.equals("turn.reasoning")?800:250);
 }

 String historyFingerprint(List<ConversationHistory.Message> rows) {
   StringBuilder result=new StringBuilder();
   for(ConversationHistory.Message row:rows)result.append(row.id).append('\u0000').append(row.kind).append('\u0000').append(row.text).append('\u0000').append(row.imagePath).append('\u0001');
   return result.toString();
 }

 boolean reconcileOutgoing() {
   List<SendLedger.SeenUser> users=new ArrayList<>();
   for(ConversationHistory.Message row:historyMessages)if("user".equals(row.kind))users.add(new SendLedger.SeenUser(row.id,row.text,row.imagePath,row.turnId));
   return sends.reconcile(selectedDeviceId,thread,users);
 }

 boolean hasPendingSend() {
   for(SendLedger.Entry entry:sends.entries(selectedDeviceId,thread))
     if(entry.state.equals("pending")||entry.state.equals("receipt"))return true;
   return false;
 }

 private void updateConversationHeader() {
   updateComposerWork();

   bindComposerDraft();
   appTitle.setText(thread.isEmpty() || conversationTitle.trim().isEmpty() ? "AI Anywhere" : conversationTitle);
   String host = prefs.getString("deviceName:" + selectedDeviceId, selectedDeviceId);
   String runtime = prefs.getString("deviceAgent:" + selectedDeviceId, "");
   String source = host;
   if (!runtime.isEmpty() && !host.regionMatches(true, 0, runtime + " · ", 0, runtime.length() + 3)) {
     source = runtime + " · " + host;
   }
   deviceLabel.setText(selectedDeviceId.isEmpty() ? "选择电脑" : source);
   updateDeviceIndicator();
 }

 private void updateComposerWork() {
   if (composer != null) composer.setTaskRunning(ready && !thread.isEmpty() && thread.equals(workingThread));
 }

 private static boolean activeThreadStatus(String status) {
   return "inProgress".equals(status) || "active".equals(status) || "waiting".equals(status) || "running".equals(status);
 }

 private void showNoConversation() {
   updateComposerWork();
   showHistoryPlaceholder("尚未选择会话", ready ? "打开会话列表或新建会话，开始发送指令。" : "在会话列表中打开记录，继续发送消息。");
   LinearLayout actions = new LinearLayout(this);
   actions.setOrientation(LinearLayout.HORIZONTAL);
   welcomeAction = button("", () -> {
     if (ready) openSessions();
     else if (relayAuthenticated) devices();
     else connection();
   });
   actions.addView(welcomeAction);
   secondaryWelcomeAction = button("新建会话", this::openNewSessionDialog);
   LinearLayout.LayoutParams secLayout = new LinearLayout.LayoutParams(-2, -2);
   secLayout.setMarginStart(dp(8));
   secLayout.topMargin = dp(5);
   secondaryWelcomeAction.setLayoutParams(secLayout);
   secondaryWelcomeAction.setVisibility(ready ? View.VISIBLE : View.GONE);
   actions.addView(secondaryWelcomeAction);
   LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
   layout.setMarginStart(dp(7));
   layout.topMargin = dp(4);
   body.addView(actions, layout);
   styleWelcomeAction();
   updateWelcomeAction();
 }

 private void styleWelcomeAction() {
   welcomeAction.setTextColor(palette.primaryCtaInk);
   welcomeAction.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
   welcomeAction.setBackground(ChatSurfaceUi.ripple(this, palette, palette.primaryCtaFill,
       android.graphics.Color.TRANSPARENT, DesignTokens.RADIUS_PILL));
   if (secondaryWelcomeAction != null) styleButton(secondaryWelcomeAction);
 }

 private void updateWelcomeAction() {
   if (welcomeAction != null) {
     String label = ready ? "打开会话列表" : relayAuthenticated ? "选择电脑" : "连接电脑";
     if (!label.contentEquals(welcomeAction.getText())) welcomeAction.setText(label);
   }
   if (secondaryWelcomeAction != null) {
     secondaryWelcomeAction.setVisibility(ready ? View.VISIBLE : View.GONE);
   }
 }

 void showHistoryPlaceholder(String title,String detail) {
   updateConversationHeader();
   welcomeAction = null;
   secondaryWelcomeAction = null;
   body.removeAllViews();
   TextView heading = text(title, 22);
   heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
   heading.setTextIsSelectable(false);
   heading.setPadding(dp(10), dp(34), dp(10), 0);
   body.addView(heading);
   TextView description = text(detail, 14);
   description.setTextIsSelectable(false);
   description.setPadding(dp(10), dp(7), dp(10), dp(10));
   description.setTag(HistoryTone.MUTED);
   colorHistory(description);
   body.addView(description);
 }

 void renderConversation(boolean forceBottom) {
   if(thread.isEmpty()){showNoConversation();return;}
   updateConversationHeader();
   int oldY=historyScroll.getScrollY();
   boolean following=forceBottom||body.getHeight()-oldY-historyScroll.getHeight()<dp(100);
   welcomeAction = null;
   secondaryWelcomeAction = null;
   body.removeAllViews();
   if(!earlierSummary.cursor.isEmpty()){
     boolean loading=!earlierSummary.requestId.isEmpty();
     Button more=button(loading?"正在读取更早记录…":"读取更早记录",this::readEarlierSummary);
     more.setEnabled(ready&&!loading);
     body.addView(more);
   }
   for(ConversationHistory.Message row:earlierSummary.rows)addMessage(row.kind,row.text,"",row.imagePath,row.imageName);
   List<ConversationHistory.Message> visible=conversationStream.merge(historyMessages,showFullProcess());
   Set<String> delivered = new HashSet<>();
   for(ConversationHistory.Message row:visible) if(row.finalReply&&!row.turnId.isEmpty()) delivered.add(row.turnId);
   boolean pendingShown=false;
   for(ConversationHistory.Message row:visible) {
     boolean live=row.id.startsWith("live:");
     if(live&&!pendingShown){showPendingSends();pendingShown=true;}
     String state=conversationStream.running&&live&&"assistant".equals(row.kind)?"正在回复…":"";
     if ("user".equals(row.kind) && delivered.contains(row.turnId))
       addMessage(row.kind,row.text,state,row.imagePath,row.imageName,3,0);
     else addMessage(row.kind,row.text,state,row.imagePath,row.imageName);
   }
   if(!pendingShown)showPendingSends();
   if (body.getChildCount() == 0) {
     if (historyLoaded) showHistoryPlaceholder("暂无文字消息", "发送消息后，会在这里显示对话。");
     else showHistoryPlaceholder("会话暂未加载", ready ? "正在从电脑读取最新记录。" : "连接电脑后会自动同步。");
   }
   historyScroll.post(() -> historyScroll.scrollTo(0,
       following ? Math.max(0, body.getHeight() - historyScroll.getHeight()) : oldY));
 }

 void showPendingSends() {
   for(SendLedger.Entry entry:sends.entries(selectedDeviceId,thread)) {
     if(entry.state.equals("confirmed"))continue;
     String label=entry.state.equals("pending")?"发送中…":entry.state.equals("receipt")?"已发出，等待电脑确认…":entry.state.equals("accepted")?"已发送，等待记录同步":entry.state.equals("failed")?sendError(entry.detail):"结果待确认，请先同步记录，勿重复发送";
     int count=body.getChildCount();
     addMessage("user", entry.text, label, "", "", entry.receiptLevel(), entry.receiptChangedAt);
     if(body.getChildCount()>count)sendButton.arrive(entry.id,body.getChildAt(count));
   }
 }

 void addMessage(String kind,String value,String state) {addMessage(kind,value,state,"","");}
 void addMessage(String kind,String value,String state,String imagePath,String imageName) {
   // User rows in a device history snapshot are already present on that device.
   addMessage(kind, value, state, imagePath, imageName, kind.equals("user") ? 2 : 0, 0);
 }
 void addMessage(String kind,String value,String state,String imagePath,String imageName,int receipt,long changedAt) {
   if(value==null)value="";
   if ("user".equals(kind)) value = ProcessDisplay.user(ChatDiagnosticSession.visibleText(value), showFullProcess());
   if ("assistant".equals(kind)) value = ProcessDisplay.reply(value, showFullProcess());
   if(value.isEmpty()&&imagePath.isEmpty())return;
   LinearLayout card=new LinearLayout(this);card.setOrientation(1);
   boolean user=kind.equals("user");
   boolean assistant=kind.equals("assistant");
   boolean reply=assistant||kind.equals("progress");
   card.setTag(user ? HistoryTone.USER_CARD : HistoryTone.ASSISTANT_CARD);
   if (!user) {
     TextView role=text(assistant?agentLabel:kind.equals("progress")?"任务进度":"会话提示",11);
     role.setTextIsSelectable(false);
     role.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
     role.setPadding(dp(15),dp(10),dp(15),0);
     role.setTag(assistant ? HistoryTone.ASSISTANT_LABEL : HistoryTone.MUTED);
     card.addView(role);
   }
   TextView message = text("",16);
   message.setPadding(dp(15), dp(user ? 10 : 4), dp(15), dp(state.isEmpty() ? 11 : 4));
   message.setLineSpacing(dp(4), 1.04f);
   if (reply) message.setTag(new ReplyText(value));
   else {
     if (user) message.setTag(HistoryTone.USER_TEXT);
     ReplyText.applyLinks(this, message, value,
         user ? (palette.isObsidianMist ? palette.glow : palette.userText) : palette.accent);
   }
   card.addView(message);
   if(!imagePath.isEmpty()) {
     Button photo=button("▧ " + (imageName.isEmpty() ? "查看图片" : imageName), () -> {
       try {call("attachment.read",new JSONObject().put("path",imagePath));} catch(JSONException ignored) {}
     });
     photo.setSingleLine();photo.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);card.addView(photo);
   }
   if(!state.isEmpty()) {
     TextView badge=text(state,11);
     badge.setTextIsSelectable(false);
     badge.setPadding(dp(15),0,dp(15),dp(9));
     badge.setTag(state.startsWith("发送失败") ? HistoryTone.ERROR : user ? HistoryTone.USER_META : HistoryTone.MUTED);
     card.addView(badge);
   }
   if (user && receipt > 0) {
     LinearLayout footer = new LinearLayout(this);
     footer.setPadding(dp(12), 0, dp(12), dp(6));
     MessageReceipt.append(footer, "", receipt >= 2, changedAt, palette.userMeta, receipt == 3 ? "已完成" : "");
     card.addView(footer);
   }
   colorHistory(card);
   LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(user ? -2 : -1, -2);
   layout.gravity = user ? Gravity.END : Gravity.START;
   layout.setMarginStart(user ? dp(52) : 0);
   layout.setMarginEnd(user ? 0 : dp(16));
   layout.topMargin = dp(4);
   layout.bottomMargin = dp(8);
   body.addView(card, layout);
 }

 void openMessageLink(String address) {
   String url = MessageLinks.webUrl(address);
   if (url == null) return;
   try {
     startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
   } catch (ActivityNotFoundException | SecurityException error) {
     notice("手机没有能打开此链接的应用。");
   }
 }

 static String sendError(String error) {
   if ("legacy_session_busy".equals(error)) return "电脑正在处理这条会话，本次消息尚未发送";
   if ("thread_active_writer_conflict".equals(error)) return "这条会话仍由其他 Codex 进程持有，本次消息尚未发送";
   if ("legacy_session_state_unavailable".equals(error)) return "暂时无法确认电脑会话状态，请刷新会话后重试";
   if ("desktop_image_unsupported".equals(error)) return "此连接器无法接收图片，请更新电脑连接器后重试";
   if(DESKTOP_INPUT_PIPE_MISSING.equals(error))return "桌面原生输入通道不可用，消息未发送";
   if("desktop_text_delivery_unavailable".equals(error)||error.startsWith("desktop_tool_unavailable:"))
     return "发送失败：桌面文本通道暂不可用";
   if(deliveryUncertain(error))return "结果待确认，请先同步记录，勿重复发送";
   return "发送失败："+error;
 }

 private static boolean deliveryUncertain(String error) {
   return "desktop_delivery_unknown".equals(error)||error.contains("timeout")
       ||error.contains("uncertain")||error.contains("unconfirmed");
 }

 void updateSendEnabled() {
   if(sendButton==null||draft==null)return;
   boolean enabled=(images==null||!images.busy())&&(draft.getText().toString().trim().length()>0||images!=null&&images.selected());
   if(enabled!=sendButton.isEnabled()) {sendButton.setEnabled(enabled);styleSendButton();}
 }

 boolean supportsChatImage() {
   return nativeImages || (currentManaged ? managedNativeImages : desktopNativeImages);
 }

 boolean canAppendToDesktop() {
   return ready && historyLoaded && !thread.isEmpty() && !currentManaged && desktopFollowupAvailable;
 }

 private void showImagePreview(JSONObject data) {
   if(data==null||data.optLong("size",0)<=0||data.optLong("size")>512*1024) {notice("图片预览暂不可用");return;}
   try {
     byte[] bytes=android.util.Base64.decode(data.getString("data"),android.util.Base64.DEFAULT);
     android.graphics.BitmapFactory.Options dimensions=new android.graphics.BitmapFactory.Options();
     dimensions.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,dimensions);
     dimensions.inJustDecodeBounds=false;dimensions.inSampleSize=1;
     while(Math.max(dimensions.outWidth,dimensions.outHeight)/dimensions.inSampleSize>1024)dimensions.inSampleSize*=2;
     android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,dimensions);
     if(bitmap==null){notice("图片预览暂不可用");return;}
     ImageView preview=new ImageView(this);preview.setAdjustViewBounds(true);preview.setImageBitmap(bitmap);
     new AlertDialog.Builder(this).setTitle("图片预览").setView(preview).setPositiveButton("关闭",null).show();
   } catch(JSONException|IllegalArgumentException invalid){notice("图片预览暂不可用");}
 }

 void submit() {
   String original=draft.getText().toString();
   if (NativeWorkspaces.matches(original)) {
     if (images.selected() || images.busy()) { notice("请先发送或移除聊天附件，再打开本机工具"); return; }
     String key=activeDraftKey, id=thread; EditText owner=draft;
     endComputerDiagnostic();
     workspaces.handle(original,id.isEmpty()?"":"computer:"+selectedDeviceId+":"+id,()->foreground&&owner==draft&&key.equals(activeDraftKey)&&id.equals(thread),this::notice);
     return;
   }
   if (PhoneWebSearch.recognizes(original)) {
     if (images.selected() || images.busy()) { notice("网页搜索只使用文字关键词。请先发送或移除附件，原草稿和附件已保留。"); return; }
     EditText owner=draft; String ownerScope=activeDraftKey, ownerThread=thread;
     endComputerDiagnostic();
     phoneWebSearch.fromComposer(original, owner, () -> draft==owner && ownerScope.equals(activeDraftKey)
         && ownerThread.equals(thread), result -> { if (foreground) notice(result); });
     return;
   }
   if (PhoneMessageRequest.recognizes(original)) {
     if (images.selected() || images.busy()) { notice("本次通信应用操作只发送文字。请先发送或移除当前附件，原草稿和附件已保留。"); return; }
     if (hasPendingSend()) { notice("上一条电脑消息的送达状态尚未确认。请先核对，消息请求仍在草稿中。"); return; }
     EditText owner=draft; String ownerScope=activeDraftKey, ownerThread=thread;
     endComputerDiagnostic();
     wechatMessages.fromComposer(original, owner, () -> draft==owner && ownerScope.equals(activeDraftKey)
         && ownerThread.equals(thread), result -> {
       if (result.status==WechatMessageAccessibilityService.Status.SENT_IN_UI && original.equals(owner.getText().toString())) owner.setText("");
       if (foreground) notice(result.text);
     });
     return;
   }
   String value=draft.getText().toString().trim();
   if((value.isEmpty()&&!images.selected())||thread.isEmpty()){notice("先选择会话并输入指令或添加附件");return;}
   if(!ready){notice("电脑连接已断开，草稿已保留");return;}
   if(!historyLoaded){notice("正在读取会话，请加载完成后发送");return;}
   if(hasPendingSend()){notice("上一条指令尚未确认，请稍候");return;}
   if(models.isUpdating()){notice("模型设置正在保存，请稍候");return;}
   if (LocalAgentPhoneTask.goal(value) != null) {
     if (images.selected()) { notice("手机任务只转交文字目标；请先发送或移除原对话附件。草稿和附件已保留。"); return; }
     endComputerDiagnostic(); localAgentUi.submitPhoneTask(value); return;
   }
   endComputerDiagnostic();
   String previousUser = "";
   for (int i = historyMessages.size() - 1; i >= 0; i--) {
     ConversationHistory.Message row = historyMessages.get(i);
     if ("user".equals(row.kind)) {
       previousUser = ChatDiagnosticSession.visibleText(row.text);
       break;
     }
   }
   if (ChatDiagnosticSession.matches(value, previousUser)) {
     String wire = beginComputerDiagnostic("computer:" + activeDraftKey, value, previousUser);
     try {
       if (images.selected()) images.send(wire);
       else if (sendTextTurn(wire, true) == null) endComputerDiagnostic();
     } catch (JSONException error) { endComputerDiagnostic(); notice("请求未发出，草稿已保留"); }
     return;
   }
   String scope = activeDraftKey;
   int connectionGeneration = generation;
   PhoneChatQuery.prepare(this, value, () -> connectionGeneration == generation && scope.equals(activeDraftKey)
       && ready && historyLoaded && !hasPendingSend() && !models.isUpdating()
       && value.equals(draft.getText().toString().trim()), message -> {
     try {
       if(images.selected())images.send(message);else sendTextTurn(message, true);
     }catch(JSONException error){notice("消息未发出，草稿已保留");}
   });
 }

 private String sendTextTurn(String value, boolean fromComposer) throws JSONException {
   return sendTurn(value, new JSONObject().put("allowDesktopTextFallback", true), fromComposer, value);
 }

 String sendAttachmentTurn(String wireText, String visibleText, JSONObject input) throws JSONException {
   String original = draft.getText().toString();
   String id = sendTurn(wireText, input, true, visibleText);
   if (id != null) attachmentDraftText.put(id, original);
   return id;
 }

 private String sendTurn(String value, JSONObject payload, boolean fromComposer, String visibleText) throws JSONException {
     Set<String> baseline=new HashSet<>();for(ConversationHistory.Message row:historyMessages)if("user".equals(row.kind))baseline.add(row.id);
     payload.put("threadId",thread).put("text",value);
     String id=call("turn.start",payload);
     if(id==null)return null;
     if (!computerDiagnosticScope.isEmpty() && value.equals(computerDiagnosticMessage)) computerDiagnosticRequest=id;
     JSONObject image = payload.optJSONObject("image");
     if (image == null) image = payload.optJSONObject("imageReference");
     String imagePath = image == null ? "" : image.optString("path", "");
     sends.discardRejectedText(selectedDeviceId,thread,visibleText,imagePath);
     sends.begin(id,selectedDeviceId,thread,visibleText,imagePath,baseline);
     if (fromComposer) {
       sendButton.begin(id, draft, draft.getText().toString());
       sendDraftKeys.put(id,activeDraftKey);
       draft.setText("");saveComposerDraft();
     }
     renderConversation(true);notice("正在发送到电脑…");scheduleHistory(400);
     return id;
 }

 private String beginComputerDiagnostic(String scope, String text) {
   return beginComputerDiagnostic(scope, text, "");
 }

 private String beginComputerDiagnostic(String scope, String text, String previousUser) {
   computerDiagnosticScope = scope;
   computerDiagnosticThread = thread;
   computerDiagnosticImages = 0;
   computerDiagnosticMessage = diagnosticSession.begin(scope, text, previousUser);
   return computerDiagnosticMessage;
 }

 void endComputerDiagnostic() {
   if (!computerDiagnosticScope.isEmpty()) diagnosticSession.end(computerDiagnosticScope);
   computerDiagnosticScope = computerDiagnosticMessage = computerDiagnosticRequest = computerDiagnosticThread = "";
 }

 boolean canSendDiagnosticScreenshot(String scope) {
   return (scope.startsWith("computer:") || scope.startsWith("new:")) && supportsChatImage();
 }

 boolean remembersDiagnosticRoot() {
   return prefs.getBoolean("rememberDiagnosticRoot", false);
 }

 boolean autoSendsDiagnosticScreenshot() {
   return remembersDiagnosticRoot() && prefs.getBoolean("autoSendDiagnosticScreenshot", false);
 }

 void setRememberDiagnosticRoot(boolean remember) {
   android.content.SharedPreferences.Editor settings = prefs.edit().putBoolean("rememberDiagnosticRoot", remember);
   if (!remember) settings.remove("autoSendDiagnosticScreenshot");
   settings.apply();
   if (!remember) {
     diagnosticSession.clear();
     endComputerDiagnostic();
   }
 }

 CheckBox diagnosticRememberChoice() {
   CheckBox choice = new CheckBox(this);
   choice.setText("以后允许只读 Root 诊断和单张截图");
   choice.setTextColor(palette.text);
   return choice;
 }

 DialogUi.Sheet openDiagnosticAuthorization() {
   boolean remembered = remembersDiagnosticRoot();
   DialogUi.Sheet sheet = popupUi.create("", "手机诊断授权", remembered ? "当前已始终允许" : "当前为逐次询问");
   sheet.content.addView(popupUi.label("在这部手机上主动发起排查后，Agent 可以运行支持的只读 Root 命令，并按需请求当前屏幕的截图。"));
   sheet.content.addView(popupUi.actionLink("本机工具", "助理、研究、文件制作、电话与小工具", ()->{sheet.dismiss();workspaces.open("");}));
   sheet.content.addView(popupUi.actionLink("手机 Agent 与本机任务", "由 AI Anywhere 自己执行；对话输入 /手机任务 加目标", () -> { sheet.dismiss(); localAgentUi.open(); }));
   if (remembered) {
     RadioGroup modes = new RadioGroup(this);
     RadioButton preview = new RadioButton(this);
     preview.setText("发送前预览");
     preview.setTextColor(palette.text);
     preview.setId(View.generateViewId());
     RadioButton automatic = new RadioButton(this);
     automatic.setText("自动发送到诊断对话");
     automatic.setTextColor(palette.text);
     automatic.setId(View.generateViewId());
     modes.addView(preview);
     modes.addView(automatic);
     modes.check(autoSendsDiagnosticScreenshot() ? automatic.getId() : preview.getId());
     modes.setOnCheckedChangeListener((group, id) -> {
       boolean enable = id == automatic.getId();
       prefs.edit().putBoolean("autoSendDiagnosticScreenshot", enable).apply();
       diagnosticSession.clear();
       endComputerDiagnostic();
       notice(enable ? "以后发起排查时，截图会直接发送到该对话" : "已恢复发送前预览");
     });
     sheet.content.addView(modes);
   }
   sheet.setPrimary(remembered ? "恢复逐次询问" : "始终允许", () -> {
     setRememberDiagnosticRoot(!remembered);
     sheet.dismiss();
     notice(remembered ? "已恢复逐次询问" : "已记住手机诊断授权");
   });
   sheet.setSecondary("关闭", sheet::dismiss);
   sheet.show();
   return sheet;
 }

 void requestDiagnosticScreenshot(String scope, java.util.function.BooleanSupplier current,
         java.util.function.Consumer<String> status) {
   if (!foreground || !canSendDiagnosticScreenshot(scope) || !current.getAsBoolean()) {
     status.accept("当前对话无法接收图片，未截图。"); return;
   }
   DiagnosticScreenshot shot = new DiagnosticScreenshot(this, scope, current, status);
   diagnosticScreenshot = shot;
   shot.request();
 }

 void cancelDiagnosticScreenshot(String scope) {
   DiagnosticScreenshot shot = diagnosticScreenshot;
   if (shot != null && shot.scope.equals(scope)) shot.cancel();
 }

 boolean sendDiagnosticScreenshot(String scope, String path) {
   if (!scope.equals(computerDiagnosticScope) || !thread.equals(computerDiagnosticThread) || !supportsChatImage()) return false;
   String caption = "这是本次排查的第 " + (++computerDiagnosticImages) + " 张手机截图。请查看画面，结合已有结果继续排查。";
   try {
     computerDiagnosticMessage = caption;
     return sendTurn(caption, new JSONObject().put("image", new JSONObject().put("path", path)), false, caption) != null;
   } catch (JSONException failure) { return false; }
 }

 private void continueComputerDiagnostic(List<ConversationHistory.Message> rows) {
   if (computerDiagnosticScope.isEmpty() || computerDiagnosticRequest.isEmpty() || !foreground
           || !thread.equals(computerDiagnosticThread)) return;
   ConversationHistory.Message reply = ConversationHistory.diagnosticReply(rows, computerDiagnosticMessage);
   if (reply == null) return;
   String scope = computerDiagnosticScope;
   String target = activeDraftKey;
   int connection = generation;
   java.util.function.BooleanSupplier current = () -> ready && connection == generation && thread.equals(computerDiagnosticThread)
           && scope.equals(computerDiagnosticScope) && target.equals(activeDraftKey);
   diagnosticSession.reply(scope, reply.id, reply.text, current, result -> {
     if (!current.getAsBoolean()) return;
     computerDiagnosticMessage = result;
     try {
       if (sendTextTurn(result, false) != null) return;
     } catch (JSONException ignored) {}
     endComputerDiagnostic();
     notice("诊断结果未能发回当前对话");
   });
 }

 @Override protected void onSaveInstanceState(Bundle state) {
   super.onSaveInstanceState(state);if(images!=null)state.putString("imagePickerScope",images.pickerScope);
 }

 protected void onActivityResult(int req,int result,Intent data) {
   if (workspaces != null && workspaces.result(req,result,data)) return;
   if (taskCenter.exports.result(req,result,data)) return;
   if (phoneWebSearch.onActivityResult(req)) return;
   if (localAgentUi != null && localAgentUi.onActivityResult(req, result, data)) return;
   super.onActivityResult(req,result,data);
   if(agentInputs.result(req,result,data))return;
   if(appUpdates.result(req,result))return;
   if(req==ImageComposer.PICK){images.result(result,data);return;}
   if(req!=88)return;
   if(result==RESULT_OK&&data!=null) {
     String value=data.getStringExtra("pairing");
     android.net.Uri pairing = pairingUri(value);
     if (pairing == null) {
       connection();
       connectionDialog.setError("配对链接格式不完整，请重新扫码或粘贴完整链接。");
       return;
     }
     connectionPairDraft=value;
     scannedPair=value;
     if (connectionServerDraft.isEmpty() && server.isEmpty()) connectionServerDraft = serverAddress(pairing);
     String target = connectionServerDraft.isEmpty() ? server : connectionServerDraft;
     connection();
     if (!matchesPairingOrigin(target, pairing)) {
       connectionDialog.setError("二维码来自其他服务器，请核对上面的服务器地址。");
     }
     return;
   }
   connection();
 }

 android.net.Uri validatedServer(String value) {
   android.net.Uri uri=android.net.Uri.parse(value);
   if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getHost().isEmpty()||uri.getUserInfo()!=null
      ||uri.getQuery()!=null||uri.getFragment()!=null||(!"".equals(uri.getPath())&&!"/".equals(uri.getPath())))
     throw new IllegalArgumentException("请输入 HTTPS 服务器地址，例如 https://example.com:8443/");
   return uri;
 }

 private static android.net.Uri pairingUri(String value) {
   if (value == null || value.isEmpty()) return null;
   android.net.Uri uri = android.net.Uri.parse(value);
   String fragment = uri.getFragment();
   if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getHost() == null
           || fragment == null || !fragment.matches("pair=v1\\.[A-Za-z0-9_-]{16}\\.[A-Za-z0-9_-]{43}")) return null;
   return uri;
 }

 private static String serverAddress(android.net.Uri uri) {
   return "https://" + uri.getEncodedAuthority() + "/";
 }

 private boolean matchesPairingOrigin(String target, android.net.Uri pairing) {
   String origin = relayOrigin(target);
   return !origin.isEmpty() && origin.equals(relayOrigin(pairing.toString()));
 }

 String connectionError(JSONObject event) {
   int code=event.optInt("code");
   if(code==4403&&event.optBoolean("directLogin"))return "此设备的登录已失效，请重新登录团队账号。";
   if(code==4003)return "配对链接无效、已使用或已过期，请重新扫码。";
   if(code==4403||code==4407)return "这台手机尚未授权，请扫码完成配对。";
   if(code==4429)return "尝试次数过多，请稍后重试。";
   if(code==4001)return "连接超时，请检查网络后重试。";
   return event.optString("message","连接失败，请检查网络和服务器地址。");
 }

 void dismissTeamDialog() {
   if(teamDialog!=null){DialogUi.Sheet previous=teamDialog;teamDialog=null;previous.dismiss();}
 }

 void showTeamLogin(boolean setup,boolean setupPending,int connection) {
   dismissTeamDialog();
   if(setupPending) {
     DialogUi.Sheet sheet=popupUi.create("团队账号","等待管理员设置",relayOrigin(server));
     teamDialog=sheet;
     sheet.content.addView(popupUi.label("此服务器还没有管理员账号。服务器管理员完成初始化后，点「重新连接」登录。"));
     sheet.setSecondary("取消",sheet::dismiss);
     sheet.setPrimary("重新连接",()->{dismissTeamDialog();js("connect("+JSONObject.quote(server)+", '')");});
     sheet.dialog.setOnDismissListener(ignored->{if(teamDialog==sheet){teamDialog=null;js("cancelConnection()");}});
     notice("等待管理员设置");sheet.show();return;
   }
   String title=setup?"设置首个团队管理员":"登录团队账号";
   DialogUi.Sheet sheet=popupUi.create("AI Anywhere",title,relayOrigin(server));
   teamDialog=sheet;
   sheet.content.addView(popupUi.label("用户名"));
   EditText username=popupUi.field("团队用户名","",false);
   sheet.content.addView(username);
   sheet.content.addView(popupUi.label("密码"));
   EditText password=popupUi.field(setup?"至少 12 个字符":"输入密码","",false);
   password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
   password.setSingleLine(true);password.setSaveEnabled(false);
   sheet.content.addView(password);
   sheet.setSecondary("取消",sheet::dismiss);
   sheet.setPrimary(setup?"设置管理员":"登录",()->{
     String name=username.getText().toString().trim(),secret=password.getText().toString();
     if(name.isEmpty()||secret.isEmpty()){sheet.setError("请输入用户名和密码。");return;}
     sheet.setError("");sheet.setBusy(true,"正在验证…");
     js("teamSignIn("+connection+","+JSONObject.quote(name)+","+JSONObject.quote(secret)+")");
     password.setText("");
   });
   sheet.dialog.setOnDismissListener(ignored->{
     password.setText("");
     if(teamDialog==sheet){teamDialog=null;js("cancelConnection()");notice("已退出团队登录。");}
   });
   notice(title);sheet.show();
 }

 void confirmTeamLogout() {
   DialogUi.Sheet sheet=popupUi.create("团队账号","退出 "+teamUsername+"？","此手机下次连接时需要重新登录。");
   sheet.setSecondary("取消",sheet::dismiss);
   sheet.setPrimary("退出",()->{sheet.dismiss();assistantChats.forgetAccount();localAgentRelay.forgetAccount();researchRoom.disconnected();taskCenter.close();js("teamSignOut()");});
   sheet.show();
 }

 void finishConnectionError(String message) {
   if(connectionBusy){connectAfterLoad=false;pendingPairCredential=null;js("cancelConnection()");}
   connectionBusy=false;connectionAttempt++;
   connectionDialog.setError(message);
   connectionDialog.setBusy(false, "");connectionDialog.setPrimaryEnabled(true);
 }

 void connection() {
   if(connectionDialog!=null&&connectionDialog.dialog.isShowing())return;
   String description = server.isEmpty() ? "填写部署时使用的 HTTPS 服务器地址，或扫描配对二维码。"
           : "核对服务器地址后，使用团队用户名和密码登录。";
   DialogUi.Sheet sheet=popupUi.create("连接设置", "连接团队服务器", description);
   connectionDialog=sheet;
   final boolean[] completed={false};
   completeConnection=()->{completed[0]=true;connectionBusy=false;connectionAttempt++;scannedPair="";connectionServerDraft="";connectionPairDraft="";sheet.dismiss();};
   sheet.content.addView(popupUi.label("服务器地址"));
   EditText url=popupUi.field("https://example.com:8443/",connectionServerDraft.isEmpty()?server:connectionServerDraft,false);
   url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
   url.addTextChangedListener(new android.text.TextWatcher() {
     public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
     public void onTextChanged(CharSequence text, int start, int before, int count) { sheet.setError(""); }
     public void afterTextChanged(android.text.Editable value) {}
   });
   sheet.content.addView(url);
   LinearLayout legacyPairing=new LinearLayout(this);
   legacyPairing.setOrientation(LinearLayout.VERTICAL);
   sheet.content.addView(legacyPairing);
   EditText[] pair={null};
   Runnable showPairing=()->{
     legacyPairing.removeAllViews();
     legacyPairing.addView(popupUi.actionLink("扫码配对", "扫描电脑提供的二维码，自动填入配对信息。",()->{
       connectionServerDraft=url.getText().toString().trim();connectionPairDraft="";
       scannedPair="";sheet.dismiss();
       startActivityForResult(new Intent(this,ScanActivity.class),88);
     }));
     legacyPairing.addView(popupUi.label("或粘贴配对链接"));
     pair[0]=popupUi.field("粘贴完整配对链接",connectionPairDraft.isEmpty()?scannedPair:connectionPairDraft,true);
     pair[0].setMaxLines(3);
     pair[0].setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
     legacyPairing.addView(pair[0]);
   };
   if(!connectionPairDraft.isEmpty()||!scannedPair.isEmpty())showPairing.run();
   else legacyPairing.addView(popupUi.actionLink("使用配对链接","适用于仅支持配对的旧版中继。",showPairing));
   sheet.setSecondary("取消",sheet::dismiss);
   sheet.setPrimary("连接",()->{
     if(connectionBusy)return;
     String target=url.getText().toString().trim(),credential=pair[0]==null?"":pair[0].getText().toString().trim();
     android.net.Uri pairing = pairingUri(credential);
     if (!credential.isEmpty() && pairing == null) {
       sheet.setError("配对链接格式不完整，请重新扫码或粘贴完整链接。");
       pair[0].requestFocus();
       return;
     }
     if (target.isEmpty() && pairing != null) {
       target = serverAddress(pairing);
       url.setText(target);
     }
     android.net.Uri uri;
     try { uri = validatedServer(target); }
     catch (IllegalArgumentException error) {
       sheet.setError(error.getMessage());
       url.requestFocus();
       return;
     }
     if (pairing != null && !matchesPairingOrigin(target, pairing)) {
       sheet.setError("配对链接与服务器地址不一致，请核对后重试。");
       return;
     }
     connectionServerDraft=target;connectionPairDraft=credential;connectionBusy=true;
     sheet.setError("");sheet.setBusy(true,"正在连接…");
     notice("正在连接并验证设备…");
     android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
     if(keyboard!=null)keyboard.hideSoftInputFromWindow(url.getWindowToken(),0);
     invalidateRelay();renderConversation(false);
     String normalized = serverAddress(uri);
     boolean changedRelay = !server.equals(normalized);
     if (changedRelay) {
       projectAlerts.clear();notifications.clear();
       notificationTarget = null;
       if (!relayOrigin(normalized).equals(relayOrigin(server))) {authenticatedDraftOrigin="";teamUsername="";}
       server = normalized;bindComposerDraft();
       prefs.edit().putString("server", server).apply();
     }
     if (changedRelay || !engineLoaded) loadRelayEngine(credential);
     else connectRelay(credential);
     final int attempt=++connectionAttempt;
     syncHandler.postAtTime(()->{
       if(connectionBusy&&attempt==connectionAttempt&&connectionDialog==sheet)
         finishConnectionError("连接未确认，请检查网络后重试。");
     },sheet,android.os.SystemClock.uptimeMillis()+20000);
   });
   sheet.dialog.setOnDismissListener(dialog->{
     syncHandler.removeCallbacksAndMessages(sheet);
     if(connectionDialog!=sheet)return;
     connectionDialog=null;
     completeConnection=null;
     if(completed[0])return;
     if(connectionBusy){connectAfterLoad=false;pendingPairCredential=null;connectionAttempt++;js("cancelConnection()");notice("已取消连接");}
     connectionBusy=false;
     connectionServerDraft=url.getText().toString().trim();
     connectionPairDraft=pair[0]==null?"":pair[0].getText().toString().trim();
   });
   sheet.show();
 }

protected void onResume(){super.onResume();appUpdates.resume();foreground=true;if(workspaces!=null){workspaces.media.resume();workspaces.checkins.resume();}phoneWebSearch.resume();wechatMessages.resume();OrganizerAccessibility.resume(this);if(localAgentUi!=null)localAgentUi.resume();if(diagnosticScreenshot!=null)diagnosticScreenshot.showPreview();if(assistantChats!=null)assistantChats.resume();if(researchRoom!=null)researchRoom.resume();taskCenter.resume();if(accounts!=null)accounts.setForeground(true);if(phoneShell!=null)phoneShell.setForeground(true);if(ready&&taskInbox!=null)taskInbox.beginSync();if(engine!=null){engine.onResume();if(engineLoaded)js("setForeground(true)");}updateNotificationWatch();if(ready&&!thread.isEmpty()){scheduleHistory(0);refreshApprovalStatus();}}
protected void onPause(){foreground=false;if(workspaces!=null)workspaces.media.pause();phoneWebSearch.pause();if(localAgentUi!=null)localAgentUi.pause();if(assistantChats!=null)assistantChats.pause();if(accounts!=null)accounts.setForeground(false);if(phoneShell!=null)phoneShell.setForeground(false);if(engineLoaded)js("setForeground(false)");cancelHistoryPoll();saveComposerDraft();super.onPause();appUpdates.pause();}
protected void onDestroy(){
 phoneWebSearch.close();
 wechatMessages.close();
 if(workspaces!=null)workspaces.close();
 if(localAgentUi!=null)localAgentUi.close();
 if(localAgentRelay!=null)localAgentRelay.destroy();
 OrganizerAccessibility.release(this);
 if(diagnosticSession!=null)diagnosticSession.clear();
 if(phoneQuerySheet!=null)phoneQuerySheet.dismiss();
 appUpdates.close();if(taskInbox!=null)taskInbox.close();if(assistantChats!=null)assistantChats.destroy();if(researchRoom!=null)researchRoom.destroy();taskCenter.close();if(accounts!=null)accounts.close();if(models!=null)models.select("",false);if(phoneShell!=null)phoneShell.close();dismissApprovalDialog();syncHandler.removeCallbacksAndMessages(null);dismissDeviceSheet();if(connectionDialog!=null)connectionDialog.dismiss();if(sessionDrawer!=null)sessionDrawer.dismiss();if(actionsSheet!=null)actionsSheet.dismiss();engine.destroy();super.onDestroy();}

 private void resetAgentStatus() {
   desktopProjectsAvailable = false;
   sessionProjectPath = sessionProjectName = projectListRequest = "";
   if (projectPicker != null) projectPicker.dismiss();
   projectPicker = null;
   updateProjectFilter();
   agentId = "codex";
   agentLabel = "Codex";
   agentTierName = "";
   accountControlAvailable = true;
   accountQuotaAvailable = true;
   nativeImages = desktopNativeImages = managedNativeImages = currentManaged = false;
   desktopFollowupAvailable = false;
   connectorAllowFullAccess = false;
   connectorDefaultPermission = "ask";
   allowedRoots.clear();
   newSessionRequestId = "";
   newSessionPendingText = "";
   newSessionPendingCwd = "";
   contextTokens = -1;
   contextWindow = 0;
   updateConversationHeader();
 }

 private void applyConnectorStatus(JSONObject data) {
   String nextAgent = data.optString("agent", "codex").trim();
   agentId = nextAgent.isEmpty() ? "codex" : nextAgent;
   String nextLabel = data.optString("agentLabel", "").trim();
   agentLabel = !nextLabel.isEmpty() ? nextLabel : ("antigravity".equals(agentId) ? "Antigravity" : "Codex");
   String runtime = "antigravity".equals(agentId) ? "agy" : agentLabel;
   prefs.edit().putString("deviceAgent:" + selectedDeviceId, runtime).apply();
   JSONObject caps = data.optJSONObject("capabilities");
   desktopProjectsAvailable = caps != null && caps.optBoolean("desktopProjects");
   updateProjectFilter();
   nativeImages = caps != null && caps.optBoolean("nativeImages");
   desktopNativeImages = caps != null && caps.optBoolean("desktopNativeImages");
   managedNativeImages = caps != null && caps.optBoolean("managedNativeImages");
   JSONArray tools = data.optJSONArray("desktopTools");
   desktopFollowupAvailable = false;
   if (caps != null && caps.optBoolean("legacySessionAppServer") && "codex".equals(agentId)
           && "desktop".equals(data.optString("mode")) && data.optBoolean("desktopOnline")
           && data.has("desktopInputOnline") && !data.optBoolean("desktopInputOnline") && tools != null) {
     for (int i = 0; i < tools.length(); i++) {
       if ("send_message_to_thread".equals(tools.optString(i))) { desktopFollowupAvailable = true; break; }
     }
   }
   accountControlAvailable = caps == null || caps.optBoolean("accountControl", !"antigravity".equals(agentId));
   accountQuotaAvailable = caps == null ? accountControlAvailable : caps.optBoolean("accountQuota", accountControlAvailable);
   connectorAllowFullAccess = caps != null && caps.optBoolean("fullAccess", false);
   String defaultMode = caps == null ? "ask" : caps.optString("defaultPermissionMode", "ask");
   connectorDefaultPermission = ("full".equals(defaultMode) && connectorAllowFullAccess) || "auto".equals(defaultMode) ? defaultMode : "ask";
   JSONObject details = data.optJSONObject("agentDetails");
   JSONObject tier = details != null ? details.optJSONObject("tier") : null;
   agentTierName = tier != null ? tier.optString("name", "") : "";
   allowedRoots.clear();
   JSONArray roots = data.optJSONArray("allowedRoots");
   if (roots != null) {
     for (int i = 0; i < roots.length(); i++) {
       String path = roots.optString(i, "").trim();
       if (!path.isEmpty()) allowedRoots.add(path);
     }
   }
   updateConversationHeader();
   if (images != null) images.render();
   if (!thread.isEmpty()) renderConversation(false);
   else if (welcomeAction != null) updateWelcomeAction();
 }

 private void openAgentInfo() {
   DialogUi.Sheet sheet = popupUi.create("执行后端", agentLabel, "当前电脑由 " + agentLabel + " 驱动，登录凭据由电脑端 CLI 管理。");
   if (accountQuotaAvailable) {
     sheet.content.addView(popupUi.actionLink("查看 " + agentLabel + " 额度", "读取当前账号实际返回的额度窗口和重置时间。", () -> {
       sheet.dismiss(); accounts.openQuota(agentLabel);
     }));
   } else sheet.content.addView(popupUi.label("当前连接器未提供额度读取；更新电脑端连接器后可重试。"));
   if (!agentTierName.isEmpty()) {
     sheet.content.addView(popupUi.label("账号等级：" + agentTierName));
   }
   if (!allowedRoots.isEmpty()) {
     StringBuilder paths = new StringBuilder("允许的工作目录：");
     for (String root : allowedRoots) paths.append('\n').append(root);
     sheet.content.addView(popupUi.label(paths.toString()));
   }
   sheet.setPrimary("关闭", sheet::dismiss);
   sheet.show();
 }

 private void dismissApprovalDialog() {
   if (approvalDialog != null) {
     DialogUi.Sheet dialog = approvalDialog;
     approvalDialog = null;
     dialog.dismiss();
   }
 }

 private void openApprovalDialog(JSONObject item) {
   if (item == null || !ready || !foreground) return;
   String approvalId = item.optString("approvalId", "");
   if (approvalId.isEmpty()) return;
   promptedApprovalId = approvalId;
   dismissApprovalDialog();
   String kind = item.optString("kind", "action");
   String kindLabel = "command".equals(kind) ? "命令执行审批"
       : "file-change".equals(kind) ? "文件修改审批"
       : "mcp-tool".equals(kind) ? "MCP 工具审批" : "操作审批";
   DialogUi.Sheet sheet = popupUi.create(agentLabel, kindLabel, "确认是否允许执行此操作。");
   approvalDialog = sheet;
   sheet.dialog.setOnDismissListener(ignored -> { if (approvalDialog == sheet) approvalDialog = null; });
   String summary = item.optString("summary", "").trim();
   TextView detail = text(summary.isEmpty() ? kindLabel : summary, 14);
   detail.setPadding(dp(10), dp(10), dp(10), dp(10));
   detail.setBackground(surface(palette.cardSurface, 12));
   sheet.content.addView(detail, new LinearLayout.LayoutParams(-1, -2));
   sheet.setSecondary("拒绝", () -> respondApproval(approvalId, false));
   sheet.setPrimary("允许", () -> respondApproval(approvalId, true));
   sheet.show();
 }

 private void respondApproval(String approvalId, boolean approved) {
   if (!ready) { notice("电脑连接已断开"); return; }
   try {
     call("approval.respond", new JSONObject()
         .put("approvalId", approvalId)
         .put("threadId", thread)
         .put("approved", approved));
     dismissApprovalDialog();
     notice(approved ? "已发送允许决定…" : "已发送拒绝决定…");
   } catch (JSONException ignored) {}
 }

 private void adoptNewSession(String createdThreadId, String promptText) {
   if (createdThreadId == null || createdThreadId.isEmpty()) return;
   if (thread.equals(createdThreadId)) return;
   thread = createdThreadId;
   if (!computerDiagnosticScope.isEmpty() && computerDiagnosticScope.startsWith("new:")) computerDiagnosticThread = thread;
   String firstLine = promptText == null ? "" : promptText.split("\\r?\\n", 2)[0].trim();
   if (firstLine.length() > 80) firstLine = firstLine.substring(0, 80);
   conversationTitle = firstLine.isEmpty() ? "新会话" : firstLine;
   prefs.edit().putString("thread:" + selectedDeviceId, thread)
       .putString("title:" + selectedDeviceId, conversationTitle).apply();
   historyMessages = new ArrayList<>();
   historySignature = "";
   historyLoaded = true;
   conversationStream.clear();earlierSummary.clear();
   models.select(thread, ready);
   updateNotificationWatch();
   updateConversationHeader();
 }

 private void updateProjectFilter() {
   if (projectFilter == null) return;
   projectFilter.setVisibility(desktopProjectsAvailable ? View.VISIBLE : View.GONE);
   projectFilter.setText(sessionProjectPath.isEmpty() ? "桌面项目 ▾" : sessionProjectName + " ▾");
   projectFilter.setContentDescription(sessionProjectPath.isEmpty()
       ? "按桌面项目筛选会话" : "当前项目 " + sessionProjectName + "，点击更改");
 }

 private void openDesktopProjects() {
   if (!ready || !desktopProjectsAvailable) return;
   DialogUi.Sheet sheet = popupUi.create(agentLabel, "桌面项目", "选择项目查看会话，也可以在该目录新建会话。");
   projectPicker = sheet;
   sheet.setSecondary("关闭", sheet::dismiss);
   sheet.show();
   requestDesktopProjects();
 }

 private void requestDesktopProjects() {
   projectPicker.content.removeAllViews();
   projectPicker.content.addView(popupUi.label("正在读取桌面项目…"));
   projectListRequest = call("desktop.projects.list", new JSONObject());
 }

 private void showDesktopProjects(JSONArray projects, String error) {
   projectListRequest = "";
   DialogUi.Sheet sheet = projectPicker;
   if (sheet == null || !sheet.dialog.isShowing()) return;
   sheet.content.removeAllViews();
   sheet.content.addView(popupUi.actionCard("全部会话", null, sessionProjectPath.isEmpty(),
       () -> selectSessionProject("", "")));
   if (projects == null) {
     sheet.content.addView(popupUi.actionCard("重新读取项目", error.isEmpty() ? "未收到项目列表" : error,
         false, this::requestDesktopProjects));
     return;
   }
   if (projects.length() == 0) sheet.content.addView(popupUi.label("没有可用的桌面项目"));
   for (int i = 0; i < projects.length(); i++) {
     JSONObject project = projects.optJSONObject(i);
     if (project == null) continue;
     String path = project.optString("path");
     if (path.isEmpty()) continue;
     String name = project.optString("name", sessionWorkspaceName(path));
     sheet.content.addView(popupUi.actionCard(name, path, path.equals(sessionProjectPath),
         () -> selectSessionProject(path, name)));
   }
 }

 private void selectSessionProject(String path, String name) {
   projectPicker.dismiss();
   sessionProjectPath = path;
   sessionProjectName = name;
   updateProjectFilter();
   if (sessionSearch != null) sessionSearch.setText("");
   refreshSessionCatalog();
 }

 private void openNewSessionDialog() {
   openNewSessionDialog("");
 }

 private void openNewSessionDialog(String project) {
   if (!ready) { notice("请先连接电脑"); return; }
   List<String> candidates = new ArrayList<>();
   Set<String> seen = new HashSet<>();
   String savedCwd = prefs.getString("newSessionCwd:" + selectedDeviceId, "").trim();
   if (!project.isEmpty() && seen.add(project.toLowerCase(Locale.ROOT))) candidates.add(project);
   if (!savedCwd.isEmpty() && seen.add(savedCwd.toLowerCase(Locale.ROOT))) candidates.add(savedCwd);
   for (String root : allowedRoots) {
     if (root != null && !root.trim().isEmpty() && seen.add(root.trim().toLowerCase(Locale.ROOT))) candidates.add(root.trim());
   }
   for (int i = 0; i < sessionPages.rows.length() && candidates.size() < 6; i++) {
     JSONObject s = sessionPages.rows.optJSONObject(i);
     String cwd = s == null ? "" : s.optString("cwd", "").trim();
     if (!cwd.isEmpty() && seen.add(cwd.toLowerCase(Locale.ROOT))) candidates.add(cwd);
   }
   String initialCwd = candidates.isEmpty() ? "" : candidates.get(0);
   DialogUi.Sheet sheet = popupUi.create(agentLabel, "新建会话", "选择项目目录并发送第一条消息。");
   if (!candidates.isEmpty()) sheet.content.addView(popupUi.label("可用工作目录"));
   EditText cwdField = popupUi.field("例如 D:\\project", initialCwd, false);
   LinearLayout candidateBox = new LinearLayout(this);
   candidateBox.setOrientation(LinearLayout.VERTICAL);
   final String[] chosenCwd = {initialCwd};
   final Runnable[] drawCandidates = new Runnable[1];
   drawCandidates[0] = () -> {
     candidateBox.removeAllViews();
     for (String dir : candidates) {
       candidateBox.addView(popupUi.actionCard(sessionWorkspaceName(dir), dir,
           dir.equalsIgnoreCase(chosenCwd[0]), () -> {
             chosenCwd[0] = dir;
             cwdField.setText(dir);
             drawCandidates[0].run();
           }));
     }
   };
   if (!candidates.isEmpty()) {
     drawCandidates[0].run();
     sheet.content.addView(candidateBox);
   }
   sheet.content.addView(popupUi.label("项目目录"));
   sheet.content.addView(cwdField);
   sheet.content.addView(popupUi.label("第一条消息"));
   EditText promptField = popupUi.field("告诉 " + agentLabel + " 要做什么…", "", true);
   sheet.content.addView(promptField);
   String[] modes = connectorAllowFullAccess ? new String[]{"ask", "auto", "full"} : new String[]{"ask", "auto"};
   final String[] selectedMode = {null};
   sheet.content.addView(popupUi.label("执行权限"));
   LinearLayout modeBox = new LinearLayout(this);
   modeBox.setOrientation(LinearLayout.VERTICAL);
   final Runnable[] drawModes = new Runnable[1];
   drawModes[0] = () -> {
     modeBox.removeAllViews();
     for (String m : modes) {
       modeBox.addView(popupUi.actionCard(permissionName(m), null, m.equals(selectedMode[0] == null ? connectorDefaultPermission : selectedMode[0]), () -> {
         selectedMode[0] = m;
         drawModes[0].run();
       }));
     }
   };
   drawModes[0].run();
   sheet.content.addView(modeBox);
   sheet.setSecondary("取消", sheet::dismiss);
   sheet.setPrimary("创建并发送", () -> {
     String humanText = promptField.getText().toString();
     if (NativeWorkspaces.matches(humanText)) {
       workspaces.handle(humanText,"",()->foreground&&sheet.dialog.isShowing(),sheet::setError);return;
     }
     if (PhoneWebSearch.recognizes(humanText)) {
       phoneWebSearch.fromComposer(humanText, sheet, () -> sheet.dialog.isShowing() && newSessionRequestId.isEmpty(), sheet::setError);
       return;
     }
     if (PhoneMessageRequest.recognizes(humanText)) {
       wechatMessages.fromComposer(humanText, sheet, () -> sheet.dialog.isShowing() && newSessionRequestId.isEmpty(), result -> {
         if (result.status == WechatMessageAccessibilityService.Status.SENT_IN_UI && humanText.equals(promptField.getText().toString())) promptField.setText("");
         sheet.setError(result.text);
       });
       return;
     }
     if (!ready) { sheet.setError("电脑连接已断开，请重试。"); return; }
     String cwd = cwdField.getText().toString().trim();
     String textVal = promptField.getText().toString().trim();
     if (textVal.isEmpty()) { sheet.setError("请输入第一条消息。"); promptField.requestFocus(); return; }
     endComputerDiagnostic();
     if (LocalAgentPhoneTask.goal(textVal) != null) {
       localAgentUi.submitPhoneTask(textVal);
       return;
     }
     if (cwd.isEmpty()) { sheet.setError("请填写工作目录。"); cwdField.requestFocus(); return; }
     String wire = ChatDiagnosticSession.matches(textVal)
             ? beginComputerDiagnostic("new:" + UUID.randomUUID(), textVal) : textVal;
     createSessionFromPrompt(sheet, cwd, wire, selectedMode[0]);
   });
   sheet.show();
 }

 private void createSessionFromPrompt(DialogUi.Sheet sheet, String cwd, String wire, String permissionMode) {
   try {
     JSONObject payload = new JSONObject().put("threadId", "").put("cwd", cwd).put("text", wire);
     if (permissionMode != null) payload.put("permissionMode", permissionMode);
     String id = call("turn.start", payload);
     if (id == null) { endComputerDiagnostic(); return; }
     if (!computerDiagnosticScope.isEmpty()) computerDiagnosticRequest = id;
     newSessionRequestId = id;
     newSessionPendingText = wire;
     newSessionPendingCwd = cwd;
     prefs.edit().putString("newSessionCwd:" + selectedDeviceId, cwd).apply();
     thread = "";
     historyMessages = new ArrayList<>();
     historySignature = "";
     historyLoaded = false;
     conversationStream.clear();earlierSummary.clear();
     conversationTitle = "";
     sheet.dismiss();
     showHistoryPlaceholder("正在创建会话…", "已发送到 " + agentLabel + "，等待返回结果。");
   } catch (JSONException ex) {
     sheet.setError("无法发起请求，请重试。");
   }
 }
}
