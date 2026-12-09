package local.ai.anywhere;

import android.Manifest;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Settings;
import android.provider.Telephony;
import android.telephony.PhoneNumberUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PhoneDesk {
  private static final int PICK = 0x2b11, DIAL = 0x2b12, CONTACT = 0x2b13;
  private static final Pattern CALL =
      Pattern.compile("^(?:/电话\\s*|打电话给|打给|拨打)([^，,。\\n]{1,60})(?:[，,。]\\s*(.{1,400}))?$");
  private static final Pattern TIME =
      Pattern.compile(
          "(明天|明早|明晚|今晚|今天)?\\s*(凌晨|早上|上午|下午|晚上)?\\s*(\\d{1,2})(?:点半|点(?:钟|(?:(\\d{1,2})分?))?|[:：](\\d{2}))");
  private final MainActivity activity;
  private final SharedPreferences pending;
  private String lookup = "", purpose = "";
  private int generation;

  PhoneDesk(MainActivity activity) {
    this.activity = activity;
    pending = activity.getSharedPreferences("phone_desk", Context.MODE_PRIVATE);
  }

  static boolean matches(String text) {
    String s = text.trim();
    return CALL.matcher(s).matches()
        || s.equals("/电话")
        || s.equals("/验证码")
        || s.equals("刚才那条验证码是多少")
        || s.startsWith("/勿扰")
        || s.startsWith("开勿扰")
        || s.startsWith("开启勿扰")
        || s.equals("结束限时勿扰")
        || s.equals("/通话跟进");
  }

  void open() {
    String[] items = {"SIM 拨号", "通话跟进草稿", "限时勿扰", "查看验证码短信"};
    new AlertDialog.Builder(activity)
        .setTitle("电话和手机数据")
        .setItems(
            items,
            (d, n) -> {
              if (n == 0) form("", "");
              else if (n == 1) follow();
              else if (n == 2) quiet("");
              else inbox();
            })
        .show();
  }

  void command(String raw) {
    String s = raw.trim();
    if (s.equals("/通话跟进")) {
      follow();
      return;
    }
    if (s.contains("验证码")) {
      inbox();
      return;
    }
    if (s.contains("勿扰")) {
      quiet(s);
      return;
    }
    Matcher m = CALL.matcher(s);
    if (m.matches()) {
      resolve(m.group(1).trim(), m.group(2) == null ? "" : m.group(2).trim());
      return;
    }
    form("", "");
  }

  private LinearLayout column() {
    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(LinearLayout.VERTICAL);
    int p = activity.dp(20);
    box.setPadding(p, p / 2, p, 0);
    return box;
  }

  private EditText field(LinearLayout box, String hint, String value) {
    EditText e = new EditText(activity);
    e.setHint(hint);
    e.setText(value);
    box.addView(e);
    return e;
  }

  private void form(String who, String why) {
    LinearLayout box = column();
    EditText name = field(box, "联系人姓名或号码", who), goal = field(box, "这通电话要问什么", why);
    new AlertDialog.Builder(activity)
        .setTitle("用手机 SIM 拨号")
        .setView(box)
        .setPositiveButton(
            "查找号码",
            (d, w) -> resolve(name.getText().toString().trim(), goal.getText().toString().trim()))
        .setNeutralButton(
            "从通讯录选择",
            (d, w) -> {
              purpose = goal.getText().toString().trim();
              pick();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private static boolean phone(String value) {
    return value.matches("[+]?[0-9() -]{3,32}")
        && PhoneNumberUtils.normalizeNumber(value).matches("[+]?[0-9]{3,20}");
  }

  private void resolve(String name, String why) {
    ++generation;
    lookup = name;
    purpose = why;
    if (name.isEmpty()) {
      pick();
      return;
    }
    if (phone(name)) {
      dial(name, name, why);
      return;
    }
    if (activity.checkSelfPermission(Manifest.permission.READ_CONTACTS)
        != PackageManager.PERMISSION_GRANTED) {
      activity.requestPermissions(new String[] {Manifest.permission.READ_CONTACTS}, CONTACT);
      return;
    }
    int request = generation;
    new Thread(
            () -> {
              LinkedHashMap<String, String> numbers = new LinkedHashMap<>();
              try (Cursor c =
                  activity
                      .getContentResolver()
                      .query(
                          Phone.CONTENT_URI,
                          new String[] {Phone.DISPLAY_NAME, Phone.NUMBER, Phone.CONTACT_ID},
                          Phone.DISPLAY_NAME + "=?",
                          new String[] {name},
                          null)) {
                while (c != null && c.moveToNext() && numbers.size() < 50) {
                  String number = c.getString(1);
                  if (number != null && phone(number))
                    numbers.put(
                        c.getLong(2) + " / " + PhoneNumberUtils.normalizeNumber(number), number);
                }
              } catch (RuntimeException e) {
                activity.runOnUiThread(
                    () -> {
                      if (alive(request)) pick();
                    });
                return;
              }
              activity.runOnUiThread(
                  () -> {
                    if (!alive(request)) return;
                    if (numbers.isEmpty()) {
                      activity.notice("没有找到姓名完全匹配的号码，请选择联系人");
                      pick();
                      return;
                    }
                    String[] values = numbers.values().toArray(new String[0]);
                    if (values.length == 1) {
                      dial(name, values[0], why);
                      return;
                    }
                    new AlertDialog.Builder(activity)
                        .setTitle("选择 " + name + " 的号码")
                        .setItems(values, (d, i) -> dial(name, values[i], why))
                        .setNegativeButton("取消", null)
                        .show();
                  });
            },
            "sim-contact-lookup")
        .start();
  }

  private boolean alive(int seq) {
    return seq == generation
        && !activity.isDestroyed()
        && !activity.isFinishing()
        && activity.foreground;
  }

  boolean permission(int code, int[] grants) {
    if (code != CONTACT) return false;
    if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
      resolve(lookup, purpose);
    else pick();
    return true;
  }

  private void pick() {
    try {
      activity.startActivityForResult(new Intent(Intent.ACTION_PICK, Phone.CONTENT_URI), PICK);
    } catch (android.content.ActivityNotFoundException e) {
      activity.notice("系统没有联系人选择器，请输入号码");
      form("", purpose);
    }
  }

  private void dial(String name, String number, String why) {
    if (!phone(number)) {
      activity.notice("请选择普通电话号码");
      return;
    }
    if (pending.contains("name")) {
      new AlertDialog.Builder(activity)
          .setTitle("已有待跟进的电话")
          .setMessage("换成 " + name + " 后，原跟进草稿将被覆盖。")
          .setPositiveButton("换成这通电话", (d, w) -> launchDial(name, number, why))
          .setNegativeButton("取消", null)
          .show();
    } else launchDial(name, number, why);
  }

  private void launchDial(String name, String number, String why) {
    try {
      activity.startActivityForResult(
          new Intent(
              Intent.ACTION_DIAL,
              Uri.fromParts("tel", PhoneNumberUtils.normalizeNumber(number), null)),
          DIAL);
      pending.edit().clear().putString("name", name).putString("purpose", why).apply();
    } catch (android.content.ActivityNotFoundException e) {
      activity.notice("系统拨号器不可用");
    }
  }

  boolean result(int req, int result, Intent data) {
    if (req == DIAL) {
      if (pending.contains("name")) follow();
      return true;
    }
    if (req != PICK) return false;
    if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null)
      return true;
    try (Cursor c =
        activity
            .getContentResolver()
            .query(
                data.getData(),
                new String[] {Phone.DISPLAY_NAME, Phone.NUMBER},
                null,
                null,
                null)) {
      if (c != null && c.moveToFirst() && c.getString(1) != null)
        dial(c.getString(0) == null ? c.getString(1) : c.getString(0), c.getString(1), purpose);
    } catch (RuntimeException e) {
      activity.notice("无法读取所选号码，请重新选择");
    }
    return true;
  }

  private void follow() {
    if (!pending.contains("name")) {
      activity.notice("暂无待跟进的电话");
      return;
    }
    String name = pending.getString("name", ""), why = pending.getString("purpose", "");
    LinearLayout box = column();
    TextView label = new TextView(activity);
    label.setText("收件人：" + name + (why.isEmpty() ? "" : "\n原计划：" + why) + "\n请按实际通话结果编辑跟进消息。");
    box.addView(label);
    EditText body = field(box, "实际约定或跟进消息", pending.getString("body", ""));
    AlertDialog dialog =
        new AlertDialog.Builder(activity)
            .setTitle("确认通话跟进草稿")
            .setView(box)
            .setPositiveButton("放入微信消息草稿", null)
            .setNeutralButton("取消这次跟进", (d, w) -> pending.edit().clear().apply())
            .setNegativeButton("稍后", null)
            .create();
    dialog.setOnDismissListener(
        d -> {
          if (pending.contains("name"))
            pending.edit().putString("body", body.getText().toString()).apply();
        });
    dialog.show();
    dialog
        .getButton(-1)
        .setOnClickListener(
            v -> {
              String text = body.getText().toString().trim();
              if (text.isEmpty()) {
                body.setError("先填入通话结果");
                return;
              }
              dialog.dismiss();
              activity.localAgentUi.openFollowupDraft(
                  "给" + name + "发微信说" + text, () -> pending.edit().clear().apply());
            });
  }

  private void inbox() {
    new AlertDialog.Builder(activity)
        .setTitle("查看刚收到的验证码")
        .setMessage("打开系统短信，选中需要的那条验证码短信并分享到 AI Anywhere，即可在本机查看。")
        .setPositiveButton("打开短信", (d, w) -> messages())
        .setNegativeButton("取消", null)
        .show();
  }

  private void messages() {
    String pkg = Telephony.Sms.getDefaultSmsPackage(activity);
    Intent open = pkg == null ? null : activity.getPackageManager().getLaunchIntentForPackage(pkg);
    if (open == null)
      open = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING);
    try {
      activity.startActivity(open);
    } catch (android.content.ActivityNotFoundException e) {
      activity.notice("没有可打开的系统短信应用");
    }
  }

  private void quiet(String text) {
    if (!QuietPeriod.granted(activity)) {
      new AlertDialog.Builder(activity)
          .setTitle("授予勿扰访问权限")
          .setMessage("在系统中允许 AI Anywhere 管理限时勿扰，然后再次执行这条指令。")
          .setPositiveButton(
              "系统设置",
              (d, w) -> {
                try {
                  activity.startActivity(
                      new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
                } catch (android.content.ActivityNotFoundException e) {
                  activity.notice("系统未提供勿扰授权页");
                }
              })
          .setNegativeButton("取消", null)
          .show();
      return;
    }
    if (text.equals("结束限时勿扰")) {
      try {
        QuietPeriod.stop(activity);
        activity.notice("已结束 AI Anywhere 限时勿扰");
      } catch (RuntimeException e) {
        activity.notice("系统未能结束限时勿扰");
      }
      return;
    }
    ZonedDateTime now = ZonedDateTime.now();
    Matcher m = TIME.matcher(text);
    if (m.find()) {
      int h = Integer.parseInt(m.group(3));
      int minute =
          m.group().contains("点半")
              ? 30
              : m.group(4) != null
                  ? Integer.parseInt(m.group(4))
                  : m.group(5) != null ? Integer.parseInt(m.group(5)) : 0;
      if (h < 12
          && ("下午".equals(m.group(2))
              || "晚上".equals(m.group(2))
              || "明晚".equals(m.group(1))
              || "今晚".equals(m.group(1)))) h += 12;
      if (h >= 24 || minute >= 60) {
        activity.notice("时间无效");
        return;
      }
      LocalDate date = now.toLocalDate();
      boolean tomorrow = m.group(1) != null && m.group(1).startsWith("明");
      if (tomorrow) date = date.plusDays(1);
      ZonedDateTime end = date.atTime(h, minute).atZone(now.getZone());
      if (!end.isAfter(now)) {
        if (m.group(1) != null) {
          activity.notice("结束时间已过");
          return;
        }
        end = end.plusDays(1);
      }
      confirm(end);
      return;
    }
    new TimePickerDialog(
            activity,
            (v, h, min) -> {
              ZonedDateTime t = LocalDate.now().atTime(h, min).atZone(ZoneId.systemDefault());
              confirm(t.isAfter(ZonedDateTime.now()) ? t : t.plusDays(1));
            },
            7,
            0,
            true)
        .show();
  }

  private void confirm(ZonedDateTime end) {
    String when = end.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"));
    new AlertDialog.Builder(activity)
        .setTitle("开启限时勿扰")
        .setMessage("本规则到 " + when + " 结束，保留系统已有勿扰规则。系统省电可能延后关闭时间。")
        .setPositiveButton(
            "开启",
            (d, w) -> {
              try {
                QuietPeriod.start(activity, end.toInstant().toEpochMilli());
                activity.notice("已创建限时勿扰，到 " + when + " 结束");
              } catch (RuntimeException e) {
                activity.notice("系统未能启用限时勿扰：" + e.getClass().getSimpleName());
              }
            })
        .setNegativeButton("取消", null)
        .show();
  }
}
