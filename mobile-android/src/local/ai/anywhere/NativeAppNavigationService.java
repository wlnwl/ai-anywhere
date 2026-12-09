package local.ai.anywhere;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One foreground menu navigation per user instruction. At most three visible menu pages.
 * Only a unique same-app list may scroll; no input, coordinate gestures, screenshots or network.
 */
public final class NativeAppNavigationService extends AccessibilityService {
  private static NativeAppNavigationService current;
  private final Handler main = new Handler(Looper.getMainLooper());
  private String pkg, page, last = "";
  private int stable;
  private boolean clicked;
  private long deadline;
  private Consumer<String> receipt;
  private ScrollSearch search = new ScrollSearch();

  @Override
  protected void onServiceConnected() {
    current = this;
  }

  static boolean available() {
    return current != null;
  }

  static void start(
      MainActivity a, Intent intent, String target, String label, Consumer<String> receipt) {
    NativeAppNavigationService s = current;
    if (s == null) return;
    if (s.pkg != null) {
      a.notice("已有页面导航正在执行");
      return;
    }
    s.pkg = target;
    s.page = label;
    s.receipt = receipt;
    s.clicked = false;
    s.last = "";
    s.stable = 0;
    s.search = new ScrollSearch();
    s.deadline = SystemClock.elapsedRealtime() + 15000;
    try {
      a.startActivity(intent);
      s.schedule();
    } catch (RuntimeException e) {
      s.finish("系统未打开目标应用");
    }
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent e) {
    if (pkg != null
        && e != null
        && pkg.contentEquals(e.getPackageName() == null ? "" : e.getPackageName())) schedule();
  }

  private boolean pollQueued;
  private void schedule() {
    if(pollQueued)return;pollQueued=true;
    main.postDelayed(poll, 180);
  }

  private final Runnable poll = this::inspect;

  private void inspect() {
    pollQueued=false;
    if (pkg == null) return;
    KeyguardManager guard = getSystemService(KeyguardManager.class);
    if (guard == null || guard.isKeyguardLocked()) {
      finish("导航已停止，手机已锁定");
      return;
    }
    if (SystemClock.elapsedRealtime() >= deadline) {
      finish(clicked ? "已点页面入口，未能核对新页面" : "没有找到唯一的可见页面入口");
      return;
    }
    AccessibilityNodeInfo root = getRootInActiveWindow();
    if (root == null) {
      schedule();
      return;
    }
    if (!pkg.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) {
      root.recycle();
      schedule();
      return;
    }
    ArrayDeque<AccessibilityNodeInfo> todo = new ArrayDeque<>();
    todo.add(root);
    List<AccessibilityNodeInfo> actions = new ArrayList<>();
    List<AccessibilityNodeInfo> lists = new ArrayList<>();
    StringBuilder screen = new StringBuilder();
    boolean heading = false, blocked = false, editable = false;
    int seen = 0;
    try {
      while (!todo.isEmpty() && seen++ < 1600) {
        AccessibilityNodeInfo n = todo.remove();
        try {
          if (!n.isVisibleToUser()) continue;
          if (!pkg.contentEquals(n.getPackageName() == null ? "" : n.getPackageName())) {
            blocked = true;
            break;
          }
          String text = value(n.getText()), desc = value(n.getContentDescription());
          editable |= n.isEditable();
          if (screen.length() < 16000) screen.append(text).append('\n').append(desc).append('\n');
          if (n.isPassword()
              || AssistTextPolicy.sensitive(text)
              || AssistTextPolicy.sensitive(desc)) {
            blocked = true;
            break;
          }
          if (n.isScrollable() && n.isEnabled() && !n.isEditable() && !n.isCheckable()
              && (n.getActions() & AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != 0) {
            AccessibilityNodeInfo list = AccessibilityNodeInfo.obtain(n);
            if (!lists.contains(list)) lists.add(list); else list.recycle();
          }
          if (page.equals(text) || page.equals(desc)) {
            String id = value(n.getViewIdResourceName());
            boolean title =
                (android.os.Build.VERSION.SDK_INT >= 28 && n.isHeading())
                    || id.endsWith("/action_bar_title")
                    || id.endsWith("/toolbar_title")
                    || id.endsWith("/collapsing_toolbar_title")
                    || id.endsWith("/collapsing_toolbar");
            if (title && !n.isClickable()) heading = true;
            AccessibilityNodeInfo action = clickable(n);
            if (action != null) {
              if (!actions.contains(action)) actions.add(action);
              else action.recycle();
            }
          }
          for (int j = 0; j < n.getChildCount() && todo.size() < 1500; j++) {
            AccessibilityNodeInfo child = n.getChild(j);
            if (child != null) todo.add(child);
          }
        } finally {
          n.recycle();
        }
      }
      if (blocked || !todo.isEmpty()) {
        finish("页面包含受限内容或无法完整核对，已停止");
        return;
      }
      if (heading && (clicked || actions.isEmpty())) {
        finish("已在目标应用核对到页面标题“" + page + "”");
        return;
      }
      if (actions.size() == 1 && !clicked) {
        AccessibilityNodeInfo n = actions.get(0);
        android.graphics.Rect r = new android.graphics.Rect();
        n.getBoundsInScreen(r);
        String key = n.getWindowId() + "/" + r.toShortString();
        stable = key.equals(last) ? stable + 1 : 1;
        last = key;
        if (stable >= 2) {
          clicked = true;
          if (!n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            finish("系统未接受本次页面导航");
            return;
          }
        }
      } else {
        stable = 0;
        last = "";
        if (actions.isEmpty() && !clicked && !heading) {
          String fingerprint = screen.toString();
          int decision = search.next(fingerprint, lists.size(), editable, SystemClock.elapsedRealtime());
          if (decision == ScrollSearch.STOP) {
            finish("在最多三屏的普通菜单中未找到唯一入口，未修改设置。请先亲自打开目标页面附近，再发起导航。");
            return;
          }
          if (decision == ScrollSearch.SCROLL) {
            // Never scroll an arbitrary window or choose between nested/multiple lists.
            if (!lists.get(0).performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
              finish("系统未接受菜单翻页，未修改设置。请亲自滚动到页面入口后重试。");
              return;
            }
            search.scrolled(fingerprint, SystemClock.elapsedRealtime());
          }
        }
      }
    } catch (RuntimeException e) {
      finish("应用页面已变化，未能核对结果");
      return;
    } finally {
      for (AccessibilityNodeInfo n : actions) n.recycle();
      for (AccessibilityNodeInfo n : lists) n.recycle();
      while (!todo.isEmpty()) todo.remove().recycle();
    }
    schedule();
  }

  /** Stable-screen budget shared by the actual service and deterministic host tests. */
  static final class ScrollSearch {
    static final int WAIT = 0, SCROLL = 1, STOP = 2;
    private String last = "", previous;
    private int stable, scrolls;
    private long movedAt;
    int next(String screen, int lists, boolean editable, long now) {
      if (previous != null) {
        if (now - movedAt < 600) return WAIT;
        if (previous.equals(screen)) return now - movedAt < 1600 ? WAIT : STOP;
        previous = null; last = ""; stable = 0;
      }
      stable = screen.equals(last) ? stable + 1 : 1; last = screen;
      if (stable < 2) return WAIT;
      return screen.isEmpty() || lists != 1 || editable || scrolls >= 2 ? STOP : SCROLL;
    }
    void scrolled(String screen, long now) { previous = screen; movedAt = now; scrolls++; last = ""; stable = 0; }
  }

  private static String value(CharSequence c) {
    return c == null ? "" : c.toString().trim();
  }

  private AccessibilityNodeInfo clickable(AccessibilityNodeInfo n) {
    AccessibilityNodeInfo item = AccessibilityNodeInfo.obtain(n);
    for (int i = 0; i < 3 && item != null; i++) {
      String cls = value(item.getClassName());
      if (!pkg.contentEquals(item.getPackageName() == null ? "" : item.getPackageName())
          || item.isCheckable()
          || item.isEditable()
          || !item.isEnabled()
          || cls.contains("Switch")
          || cls.contains("CheckBox")
          || cls.contains("SeekBar")) {
        item.recycle();
        return null;
      }
      if (item.isClickable()) {
        if (i > 0 && item.getChildCount() > 3) {
          item.recycle();
          return null;
        }
        for (int j = 0; j < item.getChildCount(); j++) {
          AccessibilityNodeInfo child = item.getChild(j);
          if (child == null) continue;
          boolean toggles = child.isCheckable() || child.isEditable();
          child.recycle();
          if (toggles) {
            item.recycle();
            return null;
          }
        }
        return item;
      }
      AccessibilityNodeInfo parent = item.getParent();
      item.recycle();
      item = parent;
    }
    if (item != null) item.recycle();
    return null;
  }

  private void finish(String message) {
    pollQueued=false;
    main.removeCallbacks(poll);
    pkg = null;
    page = null;
    Consumer<String> result = receipt;
    receipt = null;
    if (result != null) result.accept(message);
  }

  @Override
  public void onInterrupt() {
    finish("系统中断页面导航");
  }

  @Override
  public void onDestroy() {
    finish("页面导航服务已关闭");
    if (current == this) current = null;
    super.onDestroy();
  }
}
