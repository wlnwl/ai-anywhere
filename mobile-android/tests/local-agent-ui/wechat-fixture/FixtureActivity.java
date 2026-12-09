package local.ai.anywhere.wechatfixture;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Visible native widgets only. A click records synthetic text locally and never sends anything. */
public final class FixtureActivity extends Activity {
  private LinearLayout root;
  private String page;
  private SharedPreferences state;

  private boolean generic() {
    return getPackageName().equals("local.ai.anywhere.syntheticmessenger");
  }

  private boolean qq() {
    return getPackageName().equals("com.tencent.mobileqq");
  }

  private String localized(String chinese, String english) {
    return generic() ? english : chinese;
  }

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    FixtureProvider.guard();
    state = FixtureProvider.state(this);
    launch();
  }

  @Override
  public void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    launch();
  }

  private void launch() {
    if (state.getString("nonce", "").isEmpty()) {
      finish();
      return;
    }
    FixtureProvider.increment(this, "launches");
    home();
  }

  private void screen(String value) {
    page = value;
    FixtureProvider.commit(state.edit().putString("page", value));
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(24, 24, 24, 24);
    setContentView(root);
  }

  private TextView text(String value) {
    TextView view = new TextView(this);
    view.setText(value);
    view.setTextSize(20);
    view.setPadding(4, 12, 4, 12);
    root.addView(view);
    return view;
  }

  private Button button(String value, Runnable action) {
    Button view = new Button(this);
    view.setText(value);
    view.setContentDescription(value);
    view.setOnClickListener(v -> action.run());
    root.addView(view);
    return view;
  }

  private void home() {
    screen("home");
    if ("unrecognized".equals(state.getString("scenario", ""))) {
      text("Synthetic unknown screen");
      return;
    }
    text(generic() ? "Synthetic Messenger" : qq() ? "QQ" : "微信");
    button(
        localized("搜索", "Search"),
        () -> {
          FixtureProvider.increment(this, "search_clicks");
          search();
        });
    TextView space = text("仅含本机合成控件，没有联系人或真实消息");
    space.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    space.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout tabs = new LinearLayout(this);
    root.addView(tabs);
    String[] labels =
        generic()
            ? new String[] {"Chats", "Contacts"}
            : qq() ? new String[] {"消息", "联系人", "动态"} : new String[] {"微信", "通讯录", "发现", "我"};
    for (String label : labels) {
      TextView tab = new TextView(this);
      tab.setText(label);
      tab.setTextSize(18);
      tab.setPadding(14, 20, 14, 20);
      tab.setOnClickListener(v -> {});
      tabs.addView(tab);
    }
  }

  private void search() {
    screen("search");
    EditText query = new EditText(this);
    query.setSingleLine(true);
    query.setHint(localized("搜索", "Search"));
    query.setContentDescription(localized("搜索", "Search"));
    root.addView(query);
    LinearLayout results = new LinearLayout(this);
    results.setOrientation(LinearLayout.VERTICAL);
    root.addView(results);
    query.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int c, int f) {}

          public void onTextChanged(CharSequence s, int a, int b, int c) {
            FixtureProvider.commit(state.edit().putString("query", s.toString()));
            results.removeAllViews();
            if (!state.getString("recipient", "").equals(s.toString())) return;
            String scenario = state.getString("scenario", "");
            TextView heading = new TextView(FixtureActivity.this);
            heading.setText(
                "group".equals(scenario)
                    ? localized("群聊", "Groups")
                    : generic() ? "Contacts" : qq() ? "好友" : "联系人");
            heading.setTextSize(18);
            results.addView(heading);
            if ("missing".equals(scenario)) return;
            int count =
                ("ambiguous".equals(scenario) || "disabled_duplicate".equals(scenario)) ? 2 : 1;
            for (int i = 0; i < count; i++) {
              Button contact = new Button(FixtureActivity.this);
              contact.setText(s.toString());
              if ("disabled_duplicate".equals(scenario) && i == 1) contact.setEnabled(false);
              contact.setOnClickListener(
                  v -> {
                    FixtureProvider.increment(FixtureActivity.this, "contact_clicks");
                    chat();
                  });
              results.addView(contact);
            }
            if ("truncated".equals(scenario)) {
              Button more = new Button(FixtureActivity.this);
              more.setText("查看更多联系人");
              results.addView(more);
            }
          }

          public void afterTextChanged(Editable e) {}
        });
  }

  private void chat() {
    screen("chat");
    String recipient = state.getString("recipient", "");
    LinearLayout toolbar = new LinearLayout(this);
    root.addView(toolbar);
    Button back = new Button(this);
    back.setText(localized("返回", "Back"));
    back.setContentDescription(localized("返回", "Back"));
    back.setOnClickListener(v -> home());
    toolbar.addView(back);
    TextView title = new TextView(this);
    title.setText("wrong_title".equals(state.getString("scenario", "")) ? "另一个合成联系人" : recipient);
    title.setTextSize(20);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    Button info = new Button(this);
    info.setText(generic() ? "Chat info" : qq() ? "聊天设置" : "聊天信息");
    info.setContentDescription(info.getText());
    toolbar.addView(info);
    LinearLayout messages = new LinearLayout(this);
    messages.setOrientation(LinearLayout.VERTICAL);
    root.addView(messages, new LinearLayout.LayoutParams(-1, 0, 1));
    TextView decoy = new TextView(this);
    decoy.setText(localized("发送", "Send"));
    decoy.setTextSize(18);
    decoy.setOnClickListener(v -> FixtureProvider.increment(this, "decoy_clicks"));
    messages.addView(decoy);
    TextView previous = new TextView(this);
    previous.setText("隔离消息，六点到。");
    previous.setTextSize(18);
    LinearLayout.LayoutParams previousParams = new LinearLayout.LayoutParams(-2, -2);
    previousParams.gravity = Gravity.RIGHT;
    messages.addView(previous, previousParams);
    LinearLayout footer = new LinearLayout(this);
    footer.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(footer);
    LinearLayout inputContainer = new LinearLayout(this);
    footer.addView(inputContainer, new LinearLayout.LayoutParams(0, -2, 1));
    EditText input = new EditText(this);
    input.setContentDescription("消息");
    inputContainer.addView(input, new LinearLayout.LayoutParams(-1, -2));
    if ("draft".equals(state.getString("scenario", ""))) {
      input.setText("合成原有草稿，请保留");
      FixtureProvider.commit(state.edit().putString("typed", input.getText().toString()));
    }
    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int c, int f) {}

          public void onTextChanged(CharSequence s, int a, int b, int c) {
            FixtureProvider.commit(state.edit().putString("typed", s.toString()));
          }

          public void afterTextChanged(Editable e) {}
        });
    Button send = new Button(this);
    send.setText(localized("发送", "Send"));
    footer.addView(send);
    send.setOnClickListener(
        v -> {
          FixtureProvider.increment(this, "send_clicks");
          String sent = input.getText().toString();
          FixtureProvider.commit(state.edit().putString("sent_text", sent));
          if ("unconfirmed".equals(state.getString("scenario", ""))) return;
          input.setText("");
          TextView bubble = new TextView(this);
          bubble.setText(sent);
          bubble.setTextSize(18);
          LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
          params.gravity = Gravity.RIGHT;
          messages.addView(bubble, params);
        });
  }

  @Override
  public void onBackPressed() {
    if ("home".equals(page)) super.onBackPressed();
    else home();
  }
}
