package local.ai.anywhere;

import android.content.Intent;
import android.net.Uri;
import android.text.InputFilter;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import java.io.IOException;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

final class AndroidThemeUi {
    private final MainActivity activity;
    private final DialogUi ui;

    AndroidThemeUi(MainActivity activity, DialogUi ui) {
        this.activity = activity;
        this.ui = ui;
    }

    void open(AppPalette palette, Consumer<AppPalette> apply) {
        DialogUi.Sheet sheet = ui.create("外观", "GitHub 主题", null);
        for (boolean day : new boolean[] {false, true}) {
            sheet.content.addView(ui.label(day ? "浅色主题" : "深色主题"));
            for (GithubThemes.Theme theme : GithubThemes.list(activity)) {
                if (day != theme.day) continue;
                sheet.content.addView(ui.actionCard(theme.name, null, theme.id.equals(palette.preset), () -> {
                    AppPalette next = palette.withGithubTheme(theme);
                    apply.accept(next);
                    sheet.dismiss();
                }));
            }
        }

        GithubThemes.Theme imported = AppPalette.importedTheme(activity);
        if (imported != null) {
            sheet.content.addView(ui.label("已导入"));
            sheet.content.addView(ui.actionCard(imported.name, imported.day ? "浅色主题" : "深色主题",
                    AppPalette.PRESET_IMPORTED.equals(palette.preset), () -> {
                apply.accept(palette.withGithubTheme(imported));
                sheet.dismiss();
            }));
            sheet.content.addView(ui.actionLink("移除已导入主题", null, () -> {
                AppPalette.removeImportedTheme(activity);
                AppPalette next = palette;
                if (AppPalette.PRESET_IMPORTED.equals(palette.preset)) {
                    next = (palette.day ? AppPalette.DAY : AppPalette.NIGHT).withDensity(palette.compact);
                    apply.accept(next);
                }
                sheet.dismiss();
                open(next, apply);
            }));
        }
        sheet.content.addView(ui.actionLink("导入主题", "粘贴 Codex 主题代码或 JSON", () -> {
            sheet.dismiss();
            importDialog(palette, apply);
        }));
        GithubThemes.Theme source = GithubThemes.find(activity, palette.preset);
        if (source != null && !source.source.isEmpty()) {
            sheet.content.addView(ui.actionLink("在 GitHub 查看主题来源", null, () -> {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(source.source));
                if (intent.resolveActivity(activity.getPackageManager()) != null) activity.startActivity(intent);
            }));
        }
        sheet.setPrimary("完成", sheet::dismiss);
        sheet.show();
    }

    private void importDialog(AppPalette palette, Consumer<AppPalette> apply) {
        DialogUi.Sheet sheet = ui.create("外观", "导入主题", "支持 codex-theme-v1 以及兼容的主题 JSON");
        EditText field = ui.field("粘贴主题代码或 JSON", "", true);
        field.setFilters(new InputFilter[] { new InputFilter.LengthFilter(128 * 1024) });
        sheet.content.addView(field);
        sheet.setPrimary("应用主题", () -> {
            String source = field.getText().toString().trim();
            if (source.isEmpty()) {
                sheet.setError("请先粘贴主题代码或 JSON");
                return;
            }
            String script;
            try { script = GithubThemes.assetText(activity, "theme-import.js"); }
            catch (IOException failure) {
                sheet.setError("无法读取主题解析器");
                return;
            }
            sheet.setBusy(true, "正在读取");
            WebView parser = new WebView(activity);
            parser.getSettings().setJavaScriptEnabled(true);
            parser.getSettings().setBlockNetworkLoads(true);
            parser.getSettings().setAllowFileAccess(false);
            parser.getSettings().setAllowContentAccess(false);
            parser.setWebViewClient(new WebViewClient() {
                @Override public boolean onRenderProcessGone(WebView lost, android.webkit.RenderProcessGoneDetail detail) {
                    lost.destroy(); if(sheet.dialog.isShowing()){sheet.setBusy(false,"");sheet.setError("系统回收了网页内存，请重新导入主题");}return true;
                }
                @Override public void onPageFinished(WebView view, String url) {
                    view.evaluateJavascript(script + "\nparseAIAnywhereTheme(" + JSONObject.quote(source) + ")", value -> {
                        view.destroy();
                        if (!sheet.dialog.isShowing()) return;
                        sheet.setBusy(false, "");
                        try {
                            if (value == null || "null".equals(value)) throw new JSONException("Unrecognized theme");
                            apply.accept(palette.withGithubTheme(new GithubThemes.Theme(new JSONObject(value))));
                            sheet.dismiss();
                        } catch (JSONException invalid) {
                            sheet.setError("无法识别主题，请检查主题代码或 JSON");
                        }
                    });
                }
            });
            parser.loadDataWithBaseURL(null, "<!doctype html><title>Theme import</title>", "text/html", "UTF-8", null);
        });
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.show();
    }
}
