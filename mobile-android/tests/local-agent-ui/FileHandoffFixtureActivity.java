package local.ai.anywhere.qa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Opens only a synthetic granted stream and displays a receipt; cannot send or browse anything. */
public final class FileHandoffFixtureActivity extends Activity {
  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    receive(getIntent());
  }

  @Override
  public void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    receive(intent);
  }

  private void receive(Intent intent) {
    FileHandoffFixtureProvider.record(this, intent);
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(28, 28, 28, 28);
    TextView title = new TextView(this);
    title.setText("合成文件接收器");
    title.setTextSize(22);
    body.addView(title);
    TextView note = new TextView(this);
    note.setText("只在隔离模拟器读取获授权合成文件并核对字节；没有网站、联系人或发送功能。");
    body.addView(note);
    Button back = new Button(this);
    back.setText("返回 AI Anywhere");
    back.setContentDescription("返回 AI Anywhere");
    back.setOnClickListener(view -> finish());
    body.addView(back);
    setContentView(body);
  }

  @Override
  protected void onResume() {
    super.onResume();
    FileHandoffFixtureProvider.foreground(this, true);
  }

  @Override
  protected void onPause() {
    FileHandoffFixtureProvider.foreground(this, false);
    super.onPause();
  }
}
