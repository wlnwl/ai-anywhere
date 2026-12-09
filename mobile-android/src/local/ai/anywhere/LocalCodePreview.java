package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.view.WindowManager;
import android.widget.TextView;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Displays only a single code from a text selection explicitly shared by the phone user. */
final class LocalCodePreview {
  private static final Pattern MARKER =
      Pattern.compile(
          "验证码|校验码|动态码|一次性密码|verification code|one[- ]time code|security code|OTP",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{4,8}(?![0-9])");

  static String extract(String text) {
    if (text == null || text.length() > 1400) return null;
    Matcher label = MARKER.matcher(text);
    if (!label.find()) return null;
    Matcher m = DIGITS.matcher(text);
    String value = null;
    while (m.find()) {
      int distance = Math.max(0, Math.max(label.start() - m.end(), m.start() - label.end()));
      if (distance > 36) continue;
      if (value != null && !value.equals(m.group())) return null;
      value = m.group();
    }
    return value;
  }

  static boolean show(Activity activity, String shared, Runnable complete) {
    String code = extract(shared);
    if (code == null) return false;
    KeyguardManager guard = activity.getSystemService(KeyguardManager.class);
    if (guard == null || guard.isKeyguardLocked()) {
      complete.run();
      return true;
    }
    TextView content = new TextView(activity);
    int pad = (int) (24 * activity.getResources().getDisplayMetrics().density);
    content.setPadding(pad, pad, pad, pad);
    content.setTextSize(32);
    content.setText(code);
    content.setGravity(android.view.Gravity.CENTER);
    AlertDialog d =
        new AlertDialog.Builder(activity)
            .setTitle("所选短信中的验证码")
            .setView(content)
            .setPositiveButton("完成", null)
            .create();
    d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    d.setOnDismissListener(
        x -> {
          content.setText("");
          complete.run();
        });
    d.show();
    return true;
  }
}
