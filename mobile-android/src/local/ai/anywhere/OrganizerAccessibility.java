package local.ai.anywhere;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** One user-requested, visible interaction with the system clock. All methods run on the main thread. */
public final class OrganizerAccessibility extends AccessibilityService {
    enum Action {
        ALARMS("闹钟", "alarm", "alarms", "闹钟", "鬧鐘"),
        CLOCK("时钟", "clock", "world clock", "时钟", "時鐘", "世界时钟", "世界時鐘"),
        TIMER("倒计时", "timer", "倒计时", "计时器", "計時器"),
        STOPWATCH("秒表", "stopwatch", "秒表", "碼錶"),
        LIST("查看可见闹钟", "alarm", "alarms", "闹钟", "鬧鐘");
        final String title;
        final List<String> labels;
        Action(String title,String... labels) { this.title=title; this.labels=Arrays.asList(labels); }
    }
    private static OrganizerAccessibility connected;
    private static ForegroundReply awaiting;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::inspect;
    private String owner;
    private Action action;
    private ForegroundReply request;
    private boolean clicked, seenClock;
    private long expires;

    @Override protected void onServiceConnected() { super.onServiceConnected(); connected=this; }
    static boolean available() { return connected!=null; }
    static void start(MainActivity activity,Action action,Consumer<String> result) {
        OrganizerAccessibility service=connected;
        if (service==null) { result.accept("请在「设备工具 → 时钟与日历」开启系统时钟操作。"); return; }
        if (awaiting!=null && awaiting.active()) { result.accept("上一项时钟操作尚未结束。"); return; }
        if (!activity.foreground) { result.accept("请回到 AI Anywhere，再开始时钟操作。"); return; }
        Intent intent=new Intent(AlarmClock.ACTION_SHOW_ALARMS);
        ResolveInfo match=activity.getPackageManager().resolveActivity(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (match==null || !match.activityInfo.exported || "android".equals(match.activityInfo.packageName)
                || (match.activityInfo.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0) {
            result.accept("未找到默认系统时钟。可用「打开系统闹钟」选择时钟应用。"); return;
        }
        service.owner=match.activityInfo.packageName;
        service.action=action; service.request=new ForegroundReply(activity,result); awaiting=service.request;
        service.clicked=false; service.seenClock=false;
        service.expires=SystemClock.elapsedRealtime()+7000;
        service.listenTo(service.owner);
        try {
            activity.startActivity(intent.setPackage(service.owner));
            service.main.postDelayed(service.poll,180);
        } catch (android.content.ActivityNotFoundException | SecurityException error) { service.finish("系统无法打开时钟。",false); }
    }
    static void cancel(Consumer<String> result) {
        ForegroundReply current=awaiting;
        if (current==null || !current.cancel(result)) return;
        awaiting=null;
        if (connected!=null && connected.request==current) connected.clearRequest();
    }
    static void resume(MainActivity activity) {
        ForegroundReply current=awaiting;
        if (current==null || current.owner!=activity || !current.ready() || !activity.foreground) return;
        awaiting=null;
        current.deliver(activity,true);
    }
    static void release(MainActivity activity) {
        ForegroundReply current=awaiting;
        if (current==null || current.owner!=activity) return;
        current.cancel(); awaiting=null;
        if (connected!=null && connected.request==current) connected.clearRequest();
    }
    private void listenTo(String pkg) {
        AccessibilityServiceInfo info=getServiceInfo();
        if (info!=null) { info.packageNames=new String[]{pkg}; setServiceInfo(info); }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // The short-lived polling loop inspects only the requested clock while it is active.
    }
    @Override public void onInterrupt() { finish("时钟操作被系统中断。",requestedClockVisible()); }
    @Override public void onDestroy() {
        finish("系统时钟操作已关闭。",requestedClockVisible()); if (connected==this) connected=null; super.onDestroy();
    }
    private void inspect() {
        if (request==null || !request.active()) return;
        if (SystemClock.elapsedRealtime()>=expires) { finish("没有在系统时钟里确认该控件，操作未完成。",requestedClockVisible()); return; }
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root!=null) try {
            if (owner.contentEquals(root.getPackageName()==null ? "" : root.getPackageName())) {
                seenClock=true;
                if (inspectClock(root)) return;
            } else if (seenClock) { finish("已离开系统时钟，操作结束。",false); return; }
        } finally { root.recycle(); }
        main.removeCallbacks(poll);
        main.postDelayed(poll,190);
    }
    private boolean inspectClock(AccessibilityNodeInfo root) {
        // AOSP/Google Clock expose their real tab strip as "tabs". Other implementations
        // may expose a tab bar as "tab_layout" or a bottom navigation container.
        for (String id : new String[]{"tabs","tab_layout","bottom_navigation"}) {
            List<AccessibilityNodeInfo> bars=root.findAccessibilityNodeInfosByViewId(owner+":id/"+id);
            try {
                for (AccessibilityNodeInfo bar:bars) {
                    int outcome=tab(bar,false,0);
                    if (outcome!=2) continue;
                    if (action==Action.LIST) {
                        String rows=alarmRows(root);
                        if (rows==null) continue;
                        finish(rows,true);
                    } else finish("已在系统时钟确认「"+action.title+"」标签处于选中状态。",true);
                    return true;
                }
            } finally { recycle(bars); }
        }
        return false;
    }
    // Return 2 only for a confirmed selected tab. Dispatch at most one click per request.
    private int tab(AccessibilityNodeInfo node,boolean selectedParent,int depth) {
        if (depth>6 || !node.isVisibleToUser()) return 0;
        boolean selected=selectedParent || node.isSelected();
        if (labelMatches(node.getContentDescription()) || labelMatches(node.getText())) {
            if (selected) return 2;
            if (!clicked && node.isClickable() && node.isEnabled()) clicked=node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo child=node.getChild(i);
            if (child!=null) try { if (tab(child,selected,depth+1)==2) return 2; } finally { child.recycle(); }
        }
        return 0;
    }
    private boolean labelMatches(CharSequence value) {
        return value!=null && action.labels.contains(value.toString().trim().toLowerCase(java.util.Locale.ROOT));
    }
    private String alarmRows(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> times=root.findAccessibilityNodeInfosByViewId(owner+":id/digital_clock");
        List<AccessibilityNodeInfo> switches=root.findAccessibilityNodeInfosByViewId(owner+":id/onoff");
        List<String> rows=new ArrayList<>();
        try {
            for (AccessibilityNodeInfo time:times) {
                if (rows.size()>=20) break;
                if (!time.isVisibleToUser() || time.getText()==null) continue;
                String text=time.getText().toString().replaceAll("[\\p{Zs}\\s]+"," ").trim();
                if (!text.matches("(?iu)(?:(?:AM|PM|上午|下午|凌晨|中午|晚上) ?)?[\\p{Nd}]{1,2}[:：][\\p{Nd}]{2}(?: ?(?:AM|PM|上午|下午|凌晨|中午|晚上))?")) continue;
                String state="开关状态未知";
                android.graphics.Rect clock=new android.graphics.Rect(), toggle=new android.graphics.Rect();
                time.getBoundsInScreen(clock);
                AccessibilityNodeInfo match=null;
                for (AccessibilityNodeInfo button:switches) {
                    button.getBoundsInScreen(toggle);
                    if (button.isVisibleToUser() && button.isCheckable() && clock.top < toggle.bottom && toggle.top < clock.bottom) {
                        if (match!=null) { match=null; break; }
                        match=button;
                    }
                }
                if (match!=null) state=match.isChecked() ? "开启" : "关闭";
                rows.add(text+" · "+state);
            }
        } finally { recycle(times); recycle(switches); }
        return rows.isEmpty() ? null : "系统时钟当前屏幕显示的闹钟：\n"+String.join("\n",rows);
    }
    private static void recycle(List<AccessibilityNodeInfo> nodes) { for (AccessibilityNodeInfo n:nodes) n.recycle(); }
    private boolean requestedClockVisible() {
        if (owner==null) return false;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return false;
        try { return owner.contentEquals(root.getPackageName()==null ? "" : root.getPackageName()); }
        finally { root.recycle(); }
    }
    private void clearRequest() {
        main.removeCallbacks(poll); listenTo(getPackageName()); owner=null; request=null;
    }
    private void finish(String message,boolean returnToChat) {
        ForegroundReply result=request;
        if (result==null || !result.active()) return;
        clearRequest(); result.complete(message);
        MainActivity activity=(MainActivity)result.owner;
        if (activity.isFinishing() || activity.isDestroyed()) { release(activity); return; }
        if (returnToChat && !activity.foreground) try {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT|Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) { /* User may return through Back. */ }
        resume(activity);
    }
    /** Owns one reply until the original activity is foreground; cancellation never calls back. */
    static final class ForegroundReply {
        final Object owner;
        private Consumer<String> callback;
        private String message;
        ForegroundReply(Object owner,Consumer<String> callback) { this.owner=owner; this.callback=callback; }
        boolean active() { return callback!=null; }
        boolean ready() { return active() && message!=null; }
        void complete(String value) { if (active() && message==null) message=value; }
        boolean cancel(Consumer<String> expected) { if (callback!=expected) return false; cancel(); return true; }
        void cancel() { callback=null; message=null; }
        void deliver(Object resumed,boolean foreground) {
            if (!ready() || owner!=resumed || !foreground) return;
            Consumer<String> result=callback; String value=message;
            cancel(); result.accept(value);
        }
    }
}
