package local.ai.anywhere;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.HorizontalScrollView;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONTokener;
import org.json.JSONArray;

/** A foreground browser without a native JS bridge. Text leaves the view only on explicit selection. */
final class LocalAgentBrowser {
    private final MainActivity activity;
    private final SharedPreferences bookmarks;
    LocalAgentBrowser(MainActivity activity) {
        this.activity = activity;
        bookmarks = activity.getSharedPreferences("local-agent-browser", 0);
    }

    void open(String initial, Consumer<String> draft) {
        Dialog dialog = new Dialog(activity);
        dialog.setTitle("浏览网页");
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout nav = new LinearLayout(activity);
        EditText address = new EditText(activity);
        address.setSingleLine(true);
        address.setHint("网址或必应搜索词");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        nav.addView(address, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(nav);
        TextView status = new TextView(activity);
        page.addView(status);
        WebView web = new WebView(activity);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !https(request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (https(url)) { address.setText(url); status.setText(view.getTitle()); remember(url); }
            }
        });
        Runnable go = () -> {
            String value = address.getText().toString().trim();
            if (value.isEmpty()) return;
            boolean explicit = value.matches("(?is)^[a-z][a-z0-9+.-]*://.*") || value.matches("(?is)^(?:javascript|file|data|content|intent|about):.*");
            if (!explicit && !value.contains(" ") && value.matches("(?iu)^[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+(?::[0-9]+)?(?:[/?#].*)?$"))
                value = "https://" + value;
            else if (!explicit)
                value = new Uri.Builder().scheme("https").authority("www.bing.com").path("/search").appendQueryParameter("q",value).build().toString();
            if (https(value)) web.loadUrl(value); else status.setText("请输入完整的 HTTPS 地址。");
        };
        button(nav, "打开", go);
        address.setOnEditorActionListener((v,id,event) -> { go.run(); return true; });
        page.addView(web, new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions = new LinearLayout(activity);
        HorizontalScrollView bar = new HorizontalScrollView(activity);
        bar.addView(actions);
        page.addView(bar);
        button(actions, "后退", () -> { if (web.canGoBack()) web.goBack(); });
        button(actions, "前进", () -> { if (web.canGoForward()) web.goForward(); });
        button(actions, "书签", () -> showBookmarks(web, status));
        button(actions, "最近", () -> {
            ArrayList<String> visited = recent();
            if (visited.isEmpty()) { status.setText("还没有最近浏览的网页。"); return; }
            String[] urls = visited.toArray(new String[0]);
            new AlertDialog.Builder(activity).setTitle("最近浏览").setItems(urls, (d,i) -> web.loadUrl(urls[i]))
                    .setNeutralButton("清空列表",(d,w) -> { bookmarks.edit().remove("recent").apply(); status.setText("已清空最近浏览。"); })
                    .setNegativeButton("关闭",null).show();
        });
        button(actions, "带回聊天", () -> {
            String source = web.getUrl();
            if (!https(source)) { status.setText("请先打开网页。"); return; }
            web.evaluateJavascript("document.body ? document.body.innerText.slice(0,12000) : ''", raw -> {
                if (!dialog.isShowing() || !source.equals(web.getUrl())) return;
                try {
                    Object result = new JSONTokener(raw).nextValue();
                    if (!(result instanceof String) || ((String)result).trim().isEmpty()) { status.setText("没有可读取的网页正文。"); return; }
                    String visible = (String)result;
                    new AlertDialog.Builder(activity).setTitle("将网页文字加入草稿？")
                            .setMessage(source + "\n\n" + visible.substring(0, Math.min(visible.length(),500)))
                            .setNegativeButton("取消", null).setPositiveButton("加入草稿", (d,w) -> {
                                dialog.dismiss(); draft.accept("网页：" + source + "\n\n" + visible);
                            }).show();
                } catch (Exception error) { status.setText("无法读取网页正文。"); }
            });
        });
        button(nav, "关闭", dialog::dismiss);
        dialog.setContentView(page);
        dialog.setOnDismissListener(d -> { web.stopLoading(); page.removeView(web); web.destroy(); });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (https(initial)) web.loadUrl(initial);
    }

    private void showBookmarks(WebView web, TextView status) {
        String current = web.getUrl();
        Set<String> saved = new LinkedHashSet<>(bookmarks.getStringSet("urls", java.util.Collections.emptySet()));
        String[] options = saved.toArray(new String[0]);
        AlertDialog.Builder list = new AlertDialog.Builder(activity).setTitle("网页书签")
                .setItems(options, (d,i) -> { if (https(options[i])) web.loadUrl(options[i]); })
                .setNegativeButton("关闭", null);
        if (https(current)) {
            boolean included = saved.contains(current);
            list.setPositiveButton(included ? "移除本页" : "收藏本页", (d,w) -> {
                if (included) saved.remove(current); else saved.add(current);
                bookmarks.edit().putStringSet("urls", saved).apply();
                status.setText(included ? "已移除书签" : "已收藏网页");
            });
        }
        list.show();
    }

    private ArrayList<String> recent() {
        ArrayList<String> list = new ArrayList<>();
        try {
            JSONArray records = new JSONArray(bookmarks.getString("recent","[]"));
            for (int i=0; i<records.length(); i++) if (https(records.optString(i))) list.add(records.getString(i));
        } catch (org.json.JSONException ignored) { /* A fresh visit replaces unreadable history. */ }
        return list;
    }

    private void remember(String url) {
        ArrayList<String> list = recent();
        if (!list.isEmpty() && url.equals(list.get(0))) return;
        list.remove(url); list.add(0,url);
        while (list.size() > 30) list.remove(list.size()-1);
        bookmarks.edit().putString("recent",new JSONArray(list).toString()).apply();
    }

    private static boolean https(String value) {
        if (value == null || value.length() > 4096) return false;
        Uri uri = Uri.parse(value);
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
    }

    private void button(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(activity);
        button.setText(title);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-2,-2));
    }
}
