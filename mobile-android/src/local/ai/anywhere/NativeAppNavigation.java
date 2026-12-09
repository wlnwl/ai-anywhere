package local.ai.anywhere;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NativeAppNavigation {
  // Menu entries with informational/navigation semantics. Transactional controls have other
  // workflows.
  private static final Set<String> PAGES =
      new LinkedHashSet<>(
          Arrays.asList(
              "首页",
              "发现",
              "收藏",
              "我的收藏",
              "个人中心",
              "我的",
              "设置",
              "通用",
              "帮助",
              "关于",
              "显示",
              "显示与亮度",
              "声音",
              "显示设置",
              "显示和亮度",
              "电池",
              "存储",
              "存储空间",
              "关于手机",
              "通知",
              "历史记录",
              "播放列表",
              "订阅内容",
              "资料库",
              "分类",
              "目录",
              "下载内容",
              "本地文件",
              "正在播放",
              "阅读历史",
              "Home",
              "Library",
              "Favorites",
              "Settings",
              "Display",
              "Battery",
              "Storage",
              "About",
              "Help",
              "History",
              "Playlists",
              "Categories",
              "Notifications"));
  private static final Pattern COMMAND =
      Pattern.compile(
          "^(?:/应用\\s+)?在\\s*(.{1,65}?)(?:\\s*里\\s*|\\s+)(?:打开|查看|点)\\s*(.{1,40}?)(?:页面)?[。]?$");
  private final MainActivity activity;

  NativeAppNavigation(MainActivity a) {
    activity = a;
  }

  static String[] parse(String text) {
    Matcher m = COMMAND.matcher(text.trim());
    if (!m.matches()) return null;
    String app = m.group(1).trim(), page = m.group(2).trim();
    if (!PAGES.contains(page)) return null;
    return new String[] {app, page};
  }

  static boolean matches(String text) {
    return text.trim().equals("/应用导航") || parse(text) != null;
  }

  void open() {
    form("", "", activity::notice);
  }

  void handle(String raw, Consumer<String> receipt) {
    String[] task = parse(raw);
    if (task == null) {
      form("", "", receipt);
      return;
    }
    launch(task[0], task[1], receipt);
  }

  private void form(String app, String page, Consumer<String> receipt) {
    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(1);
    int pad = activity.dp(18);
    box.setPadding(pad, pad, pad, pad);
    EditText name = new EditText(activity);
    name.setSingleLine();
    name.setHint("应用名，例如 设置");
    name.setText(app);
    box.addView(name);
    android.widget.Spinner choices = new android.widget.Spinner(activity);
    String[] items = PAGES.toArray(new String[0]);
    android.widget.ArrayAdapter<String> adapter =
        new android.widget.ArrayAdapter<>(
            activity, android.R.layout.simple_spinner_dropdown_item, items);
    choices.setAdapter(adapter);
    if (PAGES.contains(page)) choices.setSelection(Arrays.asList(items).indexOf(page));
    box.addView(choices);
    new AlertDialog.Builder(activity)
        .setTitle("打开应用内的页面")
        .setView(box)
        .setPositiveButton(
            "打开页面",
            (d, w) ->
                launch(
                    name.getText().toString().trim(), (String) choices.getSelectedItem(), receipt))
        .setNegativeButton("取消", null)
        .show();
  }

  private void launch(String name, String page, Consumer<String> receipt) {
    if (!activity.foreground || !PAGES.contains(page) || name.isEmpty()) {
      activity.notice("先选择应用和页面");
      return;
    }
    Intent launch;
    try {
      if (name.equals("设置") || name.equals("系统设置") || name.equals("Settings")) {
        launch = new Intent(Settings.ACTION_SETTINGS);
        ResolveInfo target = activity.getPackageManager().resolveActivity(launch, 0);
        if (target == null || target.activityInfo == null) {
          activity.notice("没有可用系统设置入口");
          return;
        }
        launch.setClassName(target.activityInfo.packageName, target.activityInfo.name);
      } else {
        LocalAgentApps apps = new LocalAgentApps(activity);
        String pkg = CurrentChatAppResolver.select(name, apps.currentEntries(name));
        launch = activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
          activity.notice("当前用户没有该应用的启动入口");
          return;
        }
        launch.setPackage(pkg);
      }
      String pkg =
          launch.getComponent() != null
              ? launch.getComponent().getPackageName()
              : launch.getPackage();
      if (pkg == null
          || pkg.equals(activity.getPackageName())
          || pkg.equals("com.android.systemui")
          || pkg.contains("permissioncontroller")
          || pkg.contains("packageinstaller")) {
        activity.notice("该入口不支持页面导航");
        return;
      }
      if (!NativeAppNavigationService.available()) {
        new AlertDialog.Builder(activity)
            .setTitle("允许页面导航")
            .setMessage("在系统无障碍设置开启“AI Anywhere 页面导航”。每条指令只查找你指定应用内的一个菜单项。")
            .setPositiveButton(
                "系统设置",
                (d, w) -> {
                  try {
                    activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                  } catch (RuntimeException e) {
                    activity.notice("系统无障碍设置页不可用");
                  }
                })
            .setNegativeButton("取消", null)
            .show();
        return;
      }
      NativeAppNavigationService.start(activity, launch, pkg, page, receipt);
    } catch (RuntimeException e) {
      activity.notice("无法打开指定应用：" + (e.getMessage() == null ? "没有唯一的应用入口" : e.getMessage()));
    }
  }
}
