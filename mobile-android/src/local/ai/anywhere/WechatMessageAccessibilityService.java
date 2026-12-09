package local.ai.anywhere;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One human-requested visible message. The original WeChat component also hosts the shared runtime. */
public class WechatMessageAccessibilityService extends AccessibilityService {
    static final String PACKAGE = "com.tencent.mm";
    static final int MAX_RECIPIENT_CHARS = 80, MAX_MESSAGE_CHARS = 2000;
    static final long TIMEOUT_MS = 30000;
    private static WechatMessageAccessibilityService connected;
    private static WechatMessageAccessibilityService chatConnected;
    private static Call active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable inspect = this::inspect;
    private boolean inspectionQueued;
    private final Runnable expire = () -> {
        Call call = active;
        if (call != null && call.service == this) finish(call, call.machine.stopped("核对通信应用界面超时，操作停止。", false));
    };

    enum Status { NOT_SENT, CANCELLED, SEND_UNCONFIRMED, SENT_IN_UI }
    static final class Result {
        final Status status;
        final String text, message;
        final boolean confirmed, sendAttempted;
        Result(Status status, String text, boolean attempted) {
            this.status = status; this.text = text; message = text;
            confirmed = status == Status.SENT_IN_UI; sendAttempted = attempted;
        }
    }
    static final class Call {
        final Machine machine;
        final BooleanSupplier owner;
        final Consumer<Result> callback;
        boolean finished;
        WechatMessageAccessibilityService service;
        Call(String recipient, String body, BooleanSupplier owner, Consumer<Result> callback) {
            this(PACKAGE, recipient, body, owner, callback);
        }
        Call(String pkg, String recipient, String body, BooleanSupplier owner, Consumer<Result> callback) {
            machine = new Machine(pkg, recipient, body, SystemClock.elapsedRealtime());
            this.owner = owner; this.callback = callback;
        }
        void cancel() {
            Runnable cancel = () -> finish(this, machine.stopped("用户已取消。", true));
            if (Looper.myLooper() == Looper.getMainLooper()) cancel.run();
            else new Handler(Looper.getMainLooper()).post(cancel);
        }
    }

    static boolean available() { return connected != null; }
    static boolean availableForPackage(String pkg) { return PACKAGE.equals(pkg) && connected != null || chatConnected != null; }
    static boolean enabled(Context context) {
        return enabledComponent(context, WechatMessageAccessibilityService.class);
    }
    static boolean enabledForPackage(Context context, String pkg) {
        return PACKAGE.equals(pkg) && enabled(context) || enabledComponent(context, ChatMessageAccessibilityService.class);
    }
    private static boolean enabledComponent(Context context, Class<?> serviceClass) {
        String saved = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (saved == null) return false;
        ComponentName own = new ComponentName(context, serviceClass);
        for (String item : saved.split(":")) if (own.equals(ComponentName.unflattenFromString(item))) return true;
        return false;
    }
    static Call start(MainActivity activity, String recipient, String body, BooleanSupplier owner, Consumer<Result> callback) {
        return startForPackage(activity, PACKAGE, recipient, body, owner, callback);
    }
    static Call startForPackage(MainActivity activity, String pkg, String recipient, String body, BooleanSupplier owner, Consumer<Result> callback) {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Start on the UI thread");
        if (owner == null || callback == null) throw new IllegalArgumentException("Missing request owner");
        validate(recipient, body);
        Call call = new Call(pkg, recipient, body, owner, callback);
        if (active != null) { finish(call, call.machine.stopped("上一条通信应用消息请求尚未结束。", false)); return call; }
        if (!activity.foreground || activity.isFinishing() || activity.isDestroyed() || !current(call)) {
            finish(call, call.machine.stopped("原对话已不在当前前台，请重新发起。", false)); return call;
        }
        WechatMessageAccessibilityService service = PACKAGE.equals(pkg) && connected != null ? connected : chatConnected;
        if (service == null) { finish(call, call.machine.stopped("请先启用对应的单条消息无障碍服务，再回到原对话重新发送请求。", false)); return call; }
        if (service.locked()) { finish(call, call.machine.stopped("手机处于锁屏，未打开或操作通信应用。", false)); return call; }
        try {
            if (!pkg.equals(CurrentChatAppResolver.resolve(activity, pkg))) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | SecurityException unavailable) {
            finish(call, call.machine.stopped("当前资料中的指定应用已不可用，未打开其他应用。", false)); return call;
        }
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null || launch.getComponent() == null || !pkg.equals(launch.getComponent().getPackageName())) {
            finish(call, call.machine.stopped("未找到当前资料中可启动的指定应用。", false)); return call;
        }
        active = call;
        call.service = service;
        try {
            service.observePackage(pkg);
            activity.startActivity(launch);
            service.main.postDelayed(service.expire, TIMEOUT_MS);
            service.schedule(180);
        } catch (RuntimeException denied) {
            finish(call, call.machine.stopped("系统未能打开或观察指定的通信应用。", false));
        }
        return call;
    }
    static void validate(String recipient, String body) {
        if (recipient == null || recipient.isEmpty() || !recipient.equals(recipient.trim()) || recipient.length() > MAX_RECIPIENT_CHARS
                || recipient.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*") || recipient.contains("…") || recipient.contains("..."))
            throw new IllegalArgumentException("请提供完整、明确的单个联系人名称。");
        if (body == null || body.trim().isEmpty() || body.length() > MAX_MESSAGE_CHARS
                || body.indexOf('\u0000') >= 0) throw new IllegalArgumentException("请提供不超过2000字符的完整消息正文。");
    }
    private static boolean current(Call call) {
        try { return call.owner.getAsBoolean(); } catch (RuntimeException stale) { return false; }
    }
    private static void finish(Call call, Result result) {
        if (call.finished) return;
        call.finished = true;
        if (active == call) {
            active = null;
            if (call.service != null) {
                call.service.main.removeCallbacks(call.service.inspect);
                call.service.main.removeCallbacks(call.service.expire);
                call.service.inspectionQueued = false;
                call.service.restoreIdleScope();
            }
        }
        call.callback.accept(result);
    }
    protected boolean generalMessages() { return false; }
    private void observePackage(String pkg) {
        if (!generalMessages()) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) throw new IllegalStateException("Service unavailable");
        info.packageNames = new String[]{pkg}; setServiceInfo(info);
    }
    private void restoreIdleScope() {
        if (!generalMessages()) return;
        try { observePackage("local.ai.anywhere"); }
        catch (RuntimeException unavailable) { /* No active request means no window is ever inspected. */ }
    }
    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (generalMessages()) { chatConnected = this; restoreIdleScope(); }
        else connected = this;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (active != null && active.service == this && active.machine.pkg.contentEquals(event.getPackageName() == null ? "" : event.getPackageName())) {
            schedule(100);
        }
    }
    @Override public void onInterrupt() { if (active != null && active.service == this) finish(active, active.machine.stopped("通信应用操作被系统中断。", false)); }
    @Override public void onDestroy() {
        if (active != null && active.service == this) finish(active, active.machine.stopped("通信应用操作服务已关闭。", false));
        if (connected == this) connected = null;
        if (chatConnected == this) chatConnected = null;
        main.removeCallbacks(inspect); main.removeCallbacks(expire); super.onDestroy();
    }
    private boolean locked() {
        KeyguardManager manager = getSystemService(KeyguardManager.class);
        return manager == null || manager.isDeviceLocked() || manager.isKeyguardLocked();
    }
    private void inspect() {
        inspectionQueued = false;
        Call call = active;
        if (call == null || call.finished || call.service != this) return;
        if (!current(call)) { finish(call, call.machine.stopped("原请求已结束或对话已切换。", true)); return; }
        if (locked()) { finish(call, call.machine.stopped("手机已锁屏，操作停止。", false)); return; }
        Frame frame;
        try { frame = readFrame(call.machine.pkg); }
        catch (RuntimeException unreadable) { finish(call, call.machine.stopped("通信应用界面无法读取，操作停止。", false)); return; }
        try {
            Decision next = call.machine.next(frame, SystemClock.elapsedRealtime());
            if (next.result != null) { finish(call, next.result); return; }
            if (next.action != Action.WAIT) {
                // A user cancellation or owner change always wins before the actual handoff.
                if (active != call || !current(call) || locked()) { finish(call, call.machine.stopped("请求已失效，操作停止。", true)); return; }
                boolean accepted;
                if (next.action == Action.BACK) accepted = performGlobalAction(GLOBAL_ACTION_BACK);
                else if (next.action == Action.SEND) {
                    Frame fresh = readFrame(call.machine.pkg);
                    try {
                        Node input = fresh.root == null ? null : editor(fresh.root);
                        Node send = fresh.root == null ? null : sendControl(fresh.root);
                        if (!call.machine.pkg.equals(fresh.pkg) || !fresh.complete || fresh.root == null || !chat(fresh.root, call.machine.recipient, call.machine.mode)
                                || input == null || !call.machine.body.equals(input.text) || send == null || send.platform == null
                                || active != call || !current(call) || locked()) {
                            finish(call, call.machine.stopped("点击发送前的收件人或正文核对已失效，未点击发送。", false)); return;
                        }
                        call.machine.beforeBubbles = outgoing(fresh.root, call.machine.body, call.machine.mode);
                        call.machine.attempted = true;
                        accepted = send.platform.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    } finally { fresh.recycle(); }
                }
                else if (next.node == null || next.node.platform == null) accepted = false;
                else if (next.action == Action.SET_TEXT) {
                    Bundle arguments = new Bundle(); arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next.text);
                    accepted = next.node.platform.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
                } else accepted = next.node.platform.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (!accepted) { finish(call, call.machine.stopped("指定应用没有确认本次界面动作，已停止且不会重试发送。", false)); return; }
            }
        } catch (RuntimeException unavailable) {
            finish(call, call.machine.stopped("通信应用界面已变化或无法读取，操作停止。", false)); return;
        } finally { frame.recycle(); }
        if (active == call) schedule(160);
    }

    private void schedule(long delay) {
        if (inspectionQueued) return;
        inspectionQueued = true; main.postDelayed(inspect, delay);
    }

    private Frame readFrame(String expectedPackage) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
        if (!expectedPackage.equals(pkg) && keyboard(pkg)) {
            if (root != null) root.recycle(); root = null;
            List<AccessibilityWindowInfo> windows = getWindows();
            try {
                for (AccessibilityWindowInfo window : windows) {
                    if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isFocused()) continue;
                    AccessibilityNodeInfo candidate = window.getRoot();
                    if (candidate != null && expectedPackage.contentEquals(candidate.getPackageName())) { root = candidate; pkg = expectedPackage; break; }
                    if (candidate != null) candidate.recycle();
                }
            } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
        }
        Frame frame = new Frame(pkg, null);
        // Do not inspect any text belonging to another app or the keyboard.
        if (root != null && expectedPackage.equals(pkg)) {
            try { frame.root = copy(root, null, frame, 0); }
            catch (RuntimeException stale) { frame.recycle(); throw stale; }
        }
        else if (root != null) root.recycle();
        return frame;
    }
    private boolean keyboard(String pkg) {
        if (pkg.isEmpty()) return false;
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager == null) return false;
        for (InputMethodInfo input : manager.getEnabledInputMethodList()) if (pkg.equals(input.getPackageName())) return true;
        return false;
    }
    private Node copy(AccessibilityNodeInfo info, Node parent, Frame frame, int depth) {
        Node node = new Node(); node.platform = info; frame.allocated.add(info); node.parent = parent;
        if (++frame.count > 650 || depth > 22) { frame.complete = false; return node; }
        Rect bounds = new Rect(); info.getBoundsInScreen(bounds);
        node.left = bounds.left; node.top = bounds.top; node.right = bounds.right; node.bottom = bounds.bottom;
        node.visible = info.isVisibleToUser(); node.enabled = info.isEnabled();
        node.clickable = info.isClickable(); node.editable = info.isEditable(); node.password = info.isPassword();
        node.checkable = info.isCheckable();
        node.scrollable = info.isScrollable(); node.forward = (info.getActions() & AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != 0;
        node.className = info.getClassName() == null ? "" : info.getClassName().toString();
        // Never request secret values/descriptions/hints, or traverse a password subtree.
        if (!node.visible || node.password) return node;
        node.text = bounded(info.getText()); node.description = bounded(info.getContentDescription());
        if (node.editable) node.hint = bounded(info.getHintText());
        int children = info.getChildCount();
        for (int i = 0; i < children && frame.complete; i++) {
            AccessibilityNodeInfo child = info.getChild(i);
            if (child != null) node.add(copy(child, node, frame, depth + 1));
        }
        return node;
    }
    private static String bounded(CharSequence value) {
        if (value == null) return "";
        return value.length() > 4096 ? value.subSequence(0, 4096).toString() + "…" : value.toString();
    }

    /** A bounded view of the single requested app window, discarded after each decision. */
    static final class Node {
        String text = "", description = "", hint = "", className = "";
        int left, top, right, bottom;
        boolean visible = true, enabled = true, clickable, editable, password, checkable, scrollable, forward;
        Node parent;
        final List<Node> children = new ArrayList<>();
        AccessibilityNodeInfo platform;
        Node add(Node child) { child.parent = this; children.add(child); return this; }
        // Only fixed semantic labels use ASCII folding. Names and message bodies use String.equals.
        boolean says(String value) { return semanticLabel(text, value) || semanticLabel(description, value); }
        boolean inside(Node other) { return left >= other.left && top >= other.top && right <= other.right && bottom <= other.bottom && right > left && bottom > top; }
    }
    static final class Frame {
        final String pkg;
        Node root;
        boolean complete = true;
        int count;
        final List<AccessibilityNodeInfo> allocated = new ArrayList<>();
        Frame(String pkg, Node root) { this.pkg = pkg; this.root = root; }
        void recycle() { for (AccessibilityNodeInfo node : allocated) node.recycle(); allocated.clear(); }
    }
    enum Action { WAIT, BACK, CLICK, SET_TEXT, SEND }
    static final class Decision {
        final Action action;
        final Node node;
        final String text;
        final Result result;
        Decision(Action action, Node node, String text, Result result) { this.action = action; this.node = node; this.text = text; this.result = result; }
        static Decision waitForPage() { return new Decision(Action.WAIT, null, null, null); }
    }
    enum Phase { START, AFTER_DETAILS, HOME, NEW_CONTACTS, SEARCH, RESULTS, CHAT, KEYBOARD, COMPOSED, SENT, FINISHED }
    enum Mode { WECHAT, QQ, GENERIC }

    /** Pure state machine shared by host tests and the real accessibility adapter. */
    static final class Machine {
        final String pkg, recipient, body;
        final Mode mode;
        final long started;
        Phase phase = Phase.START;
        boolean seenWechat, attempted;
        boolean contactPicker;
        int beforeBubbles;
        long stableAt;
        String stableResult;
        Machine(String recipient, String body, long started) { this(PACKAGE, recipient, body, started); }
        Machine(String pkg, String recipient, String body, long started) {
            validate(recipient, body);
            if (pkg == null || pkg.length() > 120 || !pkg.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+")
                    || "local.ai.anywhere".equals(pkg)) throw new IllegalArgumentException("请提供当前资料中的明确通信应用包名。");
            this.pkg = pkg; this.recipient = recipient; this.body = body; this.started = started;
            mode = PACKAGE.equals(pkg) ? Mode.WECHAT : "com.tencent.mobileqq".equals(pkg) ? Mode.QQ : Mode.GENERIC;
        }
        String app() { return mode == Mode.WECHAT ? "微信" : mode == Mode.QQ ? "QQ" : "指定应用"; }
        Result stopped(String reason, boolean cancelled) {
            phase = Phase.FINISHED;
            if (attempted) return new Result(Status.SEND_UNCONFIRMED, "已尝试点击一次发送，但未能核对新消息；不会再次发送。请在" + app() + "自行确认。", true);
            return new Result(cancelled ? Status.CANCELLED : Status.NOT_SENT, "未发送。" + reason, false);
        }
        private Decision stop(String reason) { return new Decision(Action.WAIT, null, null, stopped(reason, false)); }
        private Decision action(Phase next, Action action, Node node, String text) { phase = next; stableAt = 0; stableResult = null; return new Decision(action, node, text, null); }
        Decision next(Frame frame, long now) {
            if (phase == Phase.FINISHED) return Decision.waitForPage();
            if (now - started >= TIMEOUT_MS) return stop("核对" + app() + "界面超时，操作停止。");
            if (!pkg.equals(frame.pkg)) {
                if (!seenWechat && phase == Phase.START && (frame.pkg.isEmpty() || "local.ai.anywhere".equals(frame.pkg)) && now - started < 2000) return Decision.waitForPage();
                return stop("已离开" + app() + "或前台应用不符合本次请求。");
            }
            seenWechat = true;
            if (frame.root == null) return Decision.waitForPage();
            if (!frame.complete) return stop("界面内容未完整读取，无法确认唯一收件人。");
            Node root = frame.root;
            if (phase == Phase.START || phase == Phase.AFTER_DETAILS || phase == Phase.HOME) {
                Node newChat = mode == Mode.GENERIC ? newChatControl(root) : null;
                if (newChat != null && communicationHome(root)) {
                    contactPicker = true;
                    return action(Phase.NEW_CONTACTS, Action.CLICK, newChat, null);
                }
                if (home(root, mode)) {
                    Node search = uniqueControl(root, 1, "搜索", "搜索按钮", "Search");
                    if (search == null || !top(search, root)) return stop("未能确认" + app() + "主页的搜索入口。");
                    return action(Phase.SEARCH, Action.CLICK, search, null);
                }
                if (phase == Phase.START && details(root, mode)) return action(Phase.AFTER_DETAILS, Action.BACK, null, null);
                if ((phase == Phase.START || phase == Phase.AFTER_DETAILS) && chat(root, null, mode)) return action(Phase.HOME, Action.BACK, null, null);
                if (phase == Phase.START && now - started >= 3500) return stop("当前不是可识别的" + app() + "主页或普通聊天页，请先回到应用主页。");
                return Decision.waitForPage();
            }
            if (phase == Phase.NEW_CONTACTS) {
                if (pickerTitle(root) == null) return Decision.waitForPage();
                Node search = searchInput(root);
                if (search != null) return action(Phase.RESULTS, Action.SET_TEXT, search, recipient);
                Node button = uniqueControl(root, 1, "搜索", "搜索按钮", "Search");
                if (button != null) return action(Phase.SEARCH, Action.CLICK, button, null);
                return Decision.waitForPage();
            }
            if (phase == Phase.SEARCH) {
                Node search = searchInput(root);
                if (search == null) return Decision.waitForPage();
                return action(Phase.RESULTS, Action.SET_TEXT, search, recipient);
            }
            if (phase == Phase.RESULTS) {
                Node search = searchInput(root);
                if (search == null || !recipient.equals(search.text)) return Decision.waitForPage();
                Selection selected = contacts(root, recipient, mode, contactPicker);
                if (selected.blocked) return stop(selected.reason);
                String signature = selected.signature;
                if (!signature.equals(stableResult)) { stableResult = signature; stableAt = now; return Decision.waitForPage(); }
                if (now - stableAt < 800) return Decision.waitForPage();
                if (selected.node == null) return stop("联系人分区未显示唯一、完整匹配的联系人。");
                return action(Phase.CHAT, Action.CLICK, selected.node, null);
            }
            if (phase == Phase.CHAT || phase == Phase.KEYBOARD) {
                if (!chat(root, recipient, mode)) {
                    if (chat(root, null, mode)) return stop("聊天顶部收件人与本次指定联系人不一致。");
                    return Decision.waitForPage();
                }
                Node editor = editor(root);
                if (editor == null) {
                    if (phase == Phase.CHAT && voice(root)) {
                        Node toggle = voiceToggle(root);
                        if (toggle != null) return action(Phase.KEYBOARD, Action.CLICK, toggle, null);
                    }
                    return Decision.waitForPage();
                }
                if (!editor.text.isEmpty()) return stop("目标聊天已有未发送草稿，未覆盖或发送它。");
                return action(Phase.COMPOSED, Action.SET_TEXT, editor, body);
            }
            if (phase == Phase.COMPOSED || phase == Phase.SENT) {
                if (!chat(root, recipient, mode)) return stop("聊天收件人或界面已变化。");
                Node editor = editor(root);
                if (editor == null) return stop("未能核对聊天输入框。");
                if (phase == Phase.SENT) {
                    if (attempted && editor.text.isEmpty() && outgoing(root, body, mode) > beforeBubbles) {
                        phase = Phase.FINISHED;
                        return new Decision(Action.WAIT, null, null, new Result(Status.SENT_IN_UI,
                                "已点击一次发送，并在" + app() + "界面核对到新出现的对应发出消息；这不代表对方已收到或已读。", true));
                    }
                    return Decision.waitForPage();
                }
                if (!body.equals(editor.text)) return stop("输入框回读与完整正文不一致，未点击发送。");
                Node send = sendControl(root);
                if (send == null) return stop("未能确认输入区唯一可用的发送按钮。");
                beforeBubbles = outgoing(root, body, mode);
                return action(Phase.SENT, Action.SEND, send, null);
            }
            return Decision.waitForPage();
        }
    }

    private static List<Node> nodes(Node root) {
        List<Node> result = new ArrayList<>(); collect(root, result); return result;
    }
    private static char asciiLower(char value) { return value >= 'A' && value <= 'Z' ? (char) (value + ('a' - 'A')) : value; }
    private static boolean semanticLabel(String actual, String expected) {
        if (actual.length() != expected.length()) return false;
        for (int i = 0; i < actual.length(); i++) if (asciiLower(actual.charAt(i)) != asciiLower(expected.charAt(i))) return false;
        return true;
    }
    private static boolean searchDescription(String description) {
        if (description.contains("搜索")) return true;
        for (int i = 0; i + 6 <= description.length(); i++)
            if (semanticLabel(description.substring(i, i + 6), "Search")) return true;
        return false;
    }
    private static void collect(Node node, List<Node> result) {
        if (!node.visible || node.password) return;
        result.add(node); for (Node child : node.children) collect(child, result);
    }
    private static boolean top(Node node, Node root) { return node.top >= root.top && node.bottom <= root.top + (root.bottom - root.top) / 3; }
    private static boolean bottom(Node node, Node root) { return node.top >= root.top + (root.bottom - root.top) / 2 && node.bottom <= root.bottom; }
    private static Node control(Node node) {
        for (int i = 0; node != null && i < 4; i++, node = node.parent) if (node.visible && node.enabled && node.clickable) return node;
        return null;
    }
    private static Node uniqueControl(Node root, int zone, String... labels) {
        Set<Node> found = new HashSet<>();
        for (Node node : nodes(root)) for (String label : labels) if (node.says(label) && !node.editable) {
            Node click = control(node);
            if (click != null && (zone == 0 || zone == 1 && top(click, root) || zone == 2 && bottom(click, root))) found.add(click);
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }
    private static boolean home(Node root, Mode mode) {
        if (mode == Mode.WECHAT) {
            for (String label : new String[]{"微信", "通讯录", "发现", "我"}) {
                Node tab = uniqueControl(root, 2, label); if (tab == null || !bottom(tab, root)) return false;
            }
        } else {
            // Require recognizable communication navigation, not just a generic search box.
            Node chats = uniqueControl(root, 2, "消息", "聊天", "Chats", "Messages");
            Node people = uniqueControl(root, 2, "联系人", "通讯录", "Contacts", "People");
            if (chats == null || people == null || chats == people || overlap(chats, people) <= 0) return false;
        }
        return editor(root) == null;
    }
    private static Node newChatControl(Node root) {
        return uniqueControl(root, 0, "新消息", "发起聊天", "新建聊天", "New message", "New chat", "Start chat");
    }
    private static boolean communicationHome(Node root) {
        if (editor(root) != null || uniqueControl(root, 1, "返回", "返回按钮", "Back") != null) return false;
        if (uniqueControl(root, 2, "消息", "聊天", "Chats", "Messages") != null) return true;
        for (Node node : nodes(root)) if (!node.editable && top(node, root)
                && (node.says("消息") || node.says("聊天") || node.says("Chats") || node.says("Messages"))) return true;
        return false;
    }
    private static Node pickerTitle(Node root) {
        Node found = null;
        for (Node node : nodes(root)) if (!node.editable && top(node, root) && (node.says("选择联系人")
                || node.says("Select a contact") || node.says("Select contact"))) {
            if (found != null) return null; found = node;
        }
        return found;
    }
    private static Node searchInput(Node root) {
        Node found = null;
        for (Node node : nodes(root)) if (node.editable && node.enabled && !node.password && top(node, root)
                && (searchDescription(node.description) || searchDescription(node.hint)
                    || uniqueControl(root, 1, "取消", "Cancel") != null)) {
            if (found != null) return null; found = node;
        }
        return found;
    }
    private static Node editor(Node root) {
        Node found = null;
        for (Node node : nodes(root)) if (node.editable && node.enabled && !node.password && bottom(node, root)) {
            if (found != null) return null; found = node;
        }
        return found;
    }
    private static boolean voice(Node root) {
        for (Node node : nodes(root)) if (bottom(node, root) && node.enabled && node.clickable && node.className.endsWith("Button")
                && (node.says("按住 说话") || node.says("按住说话"))) return true;
        return false;
    }
    private static Node voiceToggle(Node root) {
        Node toggle = uniqueControl(root, 2, "切换到键盘", "语音说话与键盘输入切换");
        if (toggle == null) return null;
        for (Node press : nodes(root)) if (press.enabled && press.clickable && press.className.endsWith("Button")
                && (press.says("按住 说话") || press.says("按住说话"))
                && Math.min(toggle.bottom, press.bottom) > Math.max(toggle.top, press.top)) {
            Node common = press.parent;
            while (common != null && !ancestor(common, toggle)) common = common.parent;
            if (common != null && common != root && bottom(common, root)) return toggle;
        }
        return null;
    }
    private static Node chatInfo(Node root, Mode mode) {
        return mode == Mode.WECHAT ? uniqueControl(root, 1, "聊天信息", "聊天详情", "更多", "Chat info")
                : uniqueControl(root, 1, "聊天信息", "聊天详情", "聊天设置", "更多", "更多选项", "Chat info", "Conversation info", "More options");
    }
    private static boolean chat(Node root, String recipient, Mode mode) {
        Node info = chatInfo(root, mode);
        Node back = uniqueControl(root, 1, "返回", "返回按钮", "Back");
        if (info == null || back == null || !top(info, root) || !top(back, root) || (editor(root) == null && !voice(root))) return false;
        if (!toolbarAligned(root, back, info)) return false;
        if (recipient == null) return true;
        int titles = 0;
        for (Node node : nodes(root)) if (!node.editable && top(node, root) && node.text.equals(recipient)) {
            // Android may omit non-important layout parents. The title must still occupy the
            // unique same toolbar row between the real left Back and right chat-info controls.
            if (node.left >= back.right && node.right <= info.left && overlap(node, back) > 0 && overlap(node, info) > 0) titles++;
        }
        return titles == 1;
    }
    private static boolean details(Node root, Mode mode) {
        Node back = uniqueControl(root, 1, "返回", "返回按钮", "Back");
        if (back == null || !top(back, root) || editor(root) != null) return false;
        for (Node node : nodes(root)) if (top(node, root) && (node.says("聊天信息") || node.says("聊天详情")
                || mode != Mode.WECHAT && (node.says("聊天设置") || node.says("Chat info") || node.says("Conversation info")))) return true;
        return false;
    }
    private static boolean ancestor(Node parent, Node child) { for (Node node = child; node != null; node = node.parent) if (node == parent) return true; return false; }
    private static int outgoing(Node root, String body, Mode mode) {
        int count = 0;
        Node input = editor(root);
        int headerBottom = toolbarBottom(root, mode);
        for (Node node : nodes(root)) if (!node.editable && node.text.equals(body) && input != null
                && headerBottom >= 0 && node.top >= headerBottom && node.bottom < input.top && node.inside(root)
                && node.left + node.right > root.left + root.right
                && node.right > root.left + (root.right - root.left) * 3 / 4) {
            boolean duplicate = false;
            for (Node parent = node.parent; parent != null && parent != root; parent = parent.parent)
                if (!parent.editable && parent.text.equals(body)) { duplicate = true; break; }
            if (!duplicate) count++;
        }
        return count;
    }

    private static int toolbarBottom(Node root, Mode mode) {
        Node info = chatInfo(root, mode);
        Node back = uniqueControl(root, 1, "返回", "返回按钮", "Back");
        if (info == null || back == null || !toolbarAligned(root, back, info)) return -1;
        for (Node parent = info.parent; parent != null && top(parent, root); parent = parent.parent)
            if (ancestor(parent, back)) return parent.bottom;
        return Math.max(info.bottom, back.bottom);
    }
    private static int overlap(Node a, Node b) { return Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top); }
    private static boolean toolbarAligned(Node root, Node back, Node info) {
        int width = root.right - root.left, height = root.bottom - root.top;
        return width > 0 && height > 0 && back.right <= root.left + width / 3
                && info.left >= root.left + width * 2 / 3 && overlap(back, info) > 0
                && Math.max(back.bottom, info.bottom) <= root.top + height / 4;
    }

    private static Node sendControl(Node root) {
        Node input = editor(root);
        if (input == null) return null;
        Node found = null;
        for (Node node : nodes(root)) if (node.enabled && node.clickable && !node.editable
                && (node.says("发送") || node.says("Send"))
                && (node.className.equals("android.widget.Button") || node.className.endsWith(".Button"))
                && node.left >= input.right && overlap(node, input) * 2 >= Math.min(node.bottom - node.top, input.bottom - input.top)
                && Math.abs(node.bottom - input.bottom) <= Math.max(node.bottom - node.top, input.bottom - input.top) / 2) {
            Node common = input.parent;
            while (common != null && !ancestor(common, node)) common = common.parent;
            // A flat accessibility tree is valid only with the same strict composer-row geometry.
            if (common == null || common != root && !bottom(common, root)) continue;
            if (found != null) return null; found = node;
        }
        return found;
    }
    private static final class Selection {
        Node node;
        boolean blocked;
        String reason = "", signature = "missing";
        Selection block(String reason) { blocked = true; this.reason = reason; return this; }
    }
    private static Selection contacts(Node root, String recipient, Mode mode, boolean contactPicker) {
        Selection result = new Selection();
        List<Node> headers = new ArrayList<>();
        for (Node node : nodes(root)) if (top(node, root) && (node.says("群成员") || node.says("群聊成员")
                || node.says("Group members") || node.says("Members")))
            return result.block("当前是群成员界面，不是可核对的个人联系人搜索。");
        for (Node node : nodes(root)) if (!node.editable && (node.says("联系人") || node.says("Contacts")
                || mode != Mode.WECHAT && (node.says("好友") || node.says("People") || node.says("Friends")))) headers.add(node);
        if (headers.size() > 1) return result.block("联系人分区不唯一，未选择任何结果。");
        if (headers.isEmpty() && contactPicker) {
            Node title = pickerTitle(root);
            if (title != null) headers.add(title);
        }
        if (headers.isEmpty()) return result;
        Node header = headers.get(0), row = header, list = header.parent;
        while (list != null) {
            // Header and rows may be separate children of a ListView, or wrapper siblings.
            boolean following = false;
            int headerIndex = list.children.indexOf(row);
            for (int i = headerIndex + 1; i < list.children.size(); i++) {
                for (Node node : nodes(list.children.get(i))) if (node.clickable || section(node) || node.says("无结果")) following = true;
            }
            if (following || list.scrollable || list.className.contains("RecyclerView") || list.className.contains("ListView")) break;
            row = list; list = list.parent;
        }
        if (list == null) return result;
        for (Node node : nodes(row)) if (more(node)) return result.block("联系人结果含查看更多提示，无法确认唯一收件人。");
        int start = list.children.indexOf(row);
        Set<Node> matches = new HashSet<>();
        boolean boundary = false;
        StringBuilder signature = new StringBuilder();
        for (int i = start + 1; i < list.children.size(); i++) {
            Node item = list.children.get(i);
            if (!item.visible || !item.inside(root)) return result.block("联系人结果未完整显示，未选择截断列表。");
            boolean end = false;
            for (Node node : nodes(item)) {
                if (more(node) || node.text.contains("…") || node.text.contains("...")) return result.block("联系人结果可能截断或尚有更多匹配，未发送。");
                if (section(node)) { end = true; break; }
                if (node.text.contains("搜索中") || node.text.contains("加载中")) return result;
            }
            if (end) { boundary = true; break; }
            for (Node target : contactRows(item)) {
                Node primary = null;
                for (Node node : nodes(target)) if (!node.editable && !node.text.isEmpty()
                        && (primary == null || node.top < primary.top || node.top == primary.top && node.left < primary.left)) primary = node;
                // Subtitles, signatures and matched snippets are never the contact's name.
                if (primary != null && primary.text.equals(recipient)) {
                    for (Node node : nodes(target)) if (node.checkable) return result.block("当前联系人是勾选项，无法确认会直接进入单人聊天；未选择或发送。");
                    if (!target.clickable || !target.enabled) return result.block("联系人分区还有不可操作的同名主名称，无法确认唯一目标；未发送。");
                    matches.add(target);
                }
            }
            // Stability uses only structural counts and the requested name, never unrelated result text.
            signature.append(item.top).append(':').append(item.bottom).append(';');
        }
        if (!boundary) for (Node parent = list; parent != null; parent = parent.parent)
            if (parent.forward) return result.block("联系人列表尚可继续滚动，当前结果不能证明唯一。");
        if (matches.size() > 1) return result.block("有多个同名联系人，请先在应用中消除歧义；未选择或发送。");
        result.node = matches.size() == 1 ? matches.iterator().next() : null;
        result.signature = signature.append('#').append(matches.size()).append(':').append(boundary).toString();
        return result;
    }
    private static boolean section(Node node) {
        for (String label : new String[]{"群聊", "群", "频道", "群成员", "群聊成员", "最近搜索", "搜索历史", "历史搜索", "最近", "聊天记录", "公众号", "小程序", "文章",
                "Groups", "Group chats", "Channels", "Group members", "Recent searches", "Recent", "Chat history"})
            if (node.says(label)) return true;
        return false;
    }
    private static List<Node> contactRows(Node item) {
        List<Node> rows = new ArrayList<>();
        // Disabled/non-clickable visible names still participate in uniqueness; never hide them.
        if (item.clickable || !item.text.isEmpty()) { rows.add(item); return rows; }
        for (Node child : item.children) if (child.visible) rows.addAll(contactRows(child));
        return rows;
    }
    private static boolean more(Node node) {
        for (String label : new String[]{"查看更多", "查看更多联系人", "更多联系人", "查看全部联系人", "查看更多好友", "更多好友", "查看全部好友",
                "更多", "More contacts", "More friends", "See all", "Show all", "More"}) if (node.says(label)) return true;
        return false;
    }
}
