package local.ai.anywhere.qa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** An actual separate-app receiver. Displays a draft and deliberately has no send/network operation. */
public final class HandoffFixtureActivity extends Activity {
    @Override public void onCreate(Bundle state){super.onCreate(state);receive(getIntent());}
    @Override public void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);receive(intent);}
    private void receive(Intent intent){
        HandoffFixtureProvider.record(this,intent);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(28,28,28,28);
        TextView heading=new TextView(this);heading.setText(HandoffFixtureProvider.LABEL);heading.setTextSize(22);body.addView(heading);
        TextView user=new TextView(this);user.setText("实际用户："+Process.myUserHandle());body.addView(user);
        TextView note=new TextView(this);note.setText("仅在隔离模拟器核对应用交接。分享文字是草稿，本页面没有发送功能。");body.addView(note);
        TextView text=new TextView(this);CharSequence draft=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);text.setText(Intent.ACTION_VIEW.equals(intent.getAction())?"合成链接（没有加载网络）：\n"+intent.getDataString():draft==null?"应用已打开":draft);text.setTextIsSelectable(true);body.addView(text);
        Button back=new Button(this);back.setText("返回 AI Anywhere");back.setAllCaps(false);back.setContentDescription("返回 AI Anywhere");back.setOnClickListener(view->finish());body.addView(back);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);setContentView(scroll);
    }
    @Override protected void onResume(){super.onResume();HandoffFixtureProvider.foreground(this,true);}
    @Override protected void onPause(){HandoffFixtureProvider.foreground(this,false);super.onPause();}
}
