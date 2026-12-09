package local.ai.anywhere.assistqa;
public final class AssistFixtureActivity extends android.app.Activity {
 public void onCreate(android.os.Bundle state){super.onCreate(state);
  if(getIntent().getBooleanExtra("secure",false))getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
  android.widget.LinearLayout layout=new android.widget.LinearLayout(this);layout.setPadding(32,90,32,32);layout.setOrientation(1);
  android.widget.TextView title=new android.widget.TextView(this);title.setText("Synthetic public research page");title.setTextSize(24);layout.addView(title);
  android.widget.TextView body=new android.widget.TextView(this);body.setText("PUBLIC_ASSIST_FIXTURE_20261209: The synthetic team agreed to compare two public papers on Friday. This page contains no account data.");body.setTextSize(20);layout.addView(body);
  setContentView(layout);
 }
}
