package local.ai.anywhere;

import android.content.ActivityNotFoundException;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline user-operated app lookup and text handoff. Does not use chat/model state. */
final class LocalAgentAppsUi {
    private final MainActivity activity;
    private final DialogUi ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();
    private final List<DialogUi.Sheet> operationSheets = new ArrayList<>();
    private LocalAgentApps apps;
    private DialogUi.Sheet browser;
    private EditText search;
    private TextView count;
    private LinearLayout results;
    private Button previous, next;
    private CheckBox workProfiles;
    private String query = "";
    private String linkUrl;
    private Consumer<String> launchReceipt;
    private int page = 1, nextPage;
    private long searchId;
    private long operationId;
    private Runnable delayedSearch;

    LocalAgentAppsUi(MainActivity activity) { this.activity = activity; ui = activity.popupUi; }

    void open() { open("", null, null); }
    void openLink(LocalAgentAppLinkQuery.Request request) { open(request.query, request.url, null); }
    void openLaunch(String name, Consumer<String> receipt) { open(name, null, receipt); }
    private void open(String initialQuery, String initialUrl, Consumer<String> onLaunch) {
        close(); apps = new LocalAgentApps(activity); query = initialQuery; linkUrl = initialUrl; launchReceipt = onLaunch;
        DialogUi.Sheet sheet = sheet(onLaunch != null ? "选择要打开的应用" : initialUrl == null ? "手机应用" : "选择打开链接的应用", onLaunch != null
                ? "选择当前资料中的应用，核对应用名称和启动入口后打开。"
                : initialUrl == null
                ? "无需模型或网络。默认仅查当前资料中可启动的应用；勾选后才包含系统允许访问的工作资料。此列表只在本机显示，不会因勾选而发送给模型。"
                : "仅列出当前资料中实际支持这个链接的应用。同名应用请核对包名；选择后仍需预览完整链接并确认。不会发送给模型，也不会改用工作资料或其他应用。");
        browser = sheet;
        search = ui.field("按应用名称或包名查找", initialQuery, false);
        search.setContentDescription("按应用名称或包名查找");
        sheet.content.addView(search);
        workProfiles = new CheckBox(activity); workProfiles.setText("包含工作资料");
        workProfiles.setContentDescription("包含工作资料"); workProfiles.setTextColor(AppPalette.read(activity).text);
        workProfiles.setChecked(false); sheet.content.addView(workProfiles);
        if (initialUrl != null || onLaunch != null) workProfiles.setVisibility(View.GONE);
        LinearLayout actions = new LinearLayout(activity);
        actions.addView(button("清空搜索", () -> search.setText("")), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(button("刷新应用列表", () -> { apps = new LocalAgentApps(activity); loadPage(1); }), new LinearLayout.LayoutParams(0, -2, 1));
        sheet.content.addView(actions);
        count = ui.label("正在查找应用…"); count.setContentDescription("应用搜索结果"); sheet.content.addView(count);
        results = new LinearLayout(activity); results.setOrientation(LinearLayout.VERTICAL); sheet.content.addView(results);
        LinearLayout pages = new LinearLayout(activity);
        previous = button("上一页", () -> loadPage(page - 1));
        next = button("下一页", () -> loadPage(nextPage));
        pages.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        pages.addView(next, new LinearLayout.LayoutParams(0, -2, 1)); sheet.content.addView(pages);
        workProfiles.setOnCheckedChangeListener((button, checked) -> { apps = new LocalAgentApps(activity); loadPage(1); });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int length, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int length) {
                query = s.toString(); searchId++;
                if (delayedSearch != null) handler.removeCallbacks(delayedSearch);
                results.removeAllViews(); previous.setEnabled(false); next.setEnabled(false); count.setText("正在查找应用…");
                delayedSearch = () -> { delayedSearch = null; loadPage(1); };
                handler.postDelayed(delayedSearch, 200);
            }
            public void afterTextChanged(Editable value) {}
        });
        sheet.setSecondary("关闭", this::close); sheet.show(); loadPage(1);
    }

    private void loadPage(int requestedPage) {
        DialogUi.Sheet owner = browser;
        if (!live(owner)) return;
        if (delayedSearch != null) { handler.removeCallbacks(delayedSearch); delayedSearch = null; }
        long request = ++searchId; LocalAgentApps source = apps; String requestedQuery = query, requestedUrl = linkUrl; boolean includeProfiles = requestedUrl == null && workProfiles.isChecked();
        previous.setEnabled(false); next.setEnabled(false); owner.setError(null); count.setText("正在查找应用…");
        new Thread(() -> {
            JSONObject found = null; String error = null;
            try { found = new JSONObject(requestedUrl == null ? source.search(requestedQuery, requestedPage, includeProfiles)
                    : source.searchLink(requestedQuery, requestedUrl, requestedPage)); }
            catch (Exception failure) { error = failure instanceof IllegalArgumentException ? failure.getMessage() : "无法读取可启动应用，请刷新重试。"; }
            JSONObject value = found; String failure = error;
            handler.post(() -> {
                if (request != searchId || browser != owner || !live(owner)) return;
                results.removeAllViews();
                if (value == null) { count.setText("尚未取得应用列表"); owner.setError(failure); return; }
                page = value.optInt("page", requestedPage); nextPage = value.isNull("next_page") ? 0 : value.optInt("next_page", 0);
                JSONArray entries = value.optJSONArray("apps"); int shown = entries == null ? 0 : entries.length();
                count.setText("共 " + value.optInt("total", shown) + " 个匹配应用 · 第 " + page + " 页");
                String profileNotice = value.optString("profile_notice");
                if (!profileNotice.isEmpty()) results.addView(ui.label(profileNotice));
                JSONArray profiles = value.optJSONArray("profiles");
                if (includeProfiles && profiles != null) for (int i = 0; i < profiles.length(); i++) {
                    JSONObject profile = profiles.optJSONObject(i);
                    if (profile != null && !profile.optBoolean("available", true))
                        results.addView(ui.label(profile.optString("label") + "：" + profile.optString("reason", "当前无法访问，请在系统中检查该资料。")));
                }
                if (shown == 0) results.addView(ui.label(requestedUrl == null ? "没有匹配的可启动应用。可以清空搜索，或检查应用名称和包名。"
                        : "当前资料没有名称匹配且支持此链接的应用。可以修改搜索词；不会自动改用浏览器或其他资料。"));
                for (int i = 0; i < shown; i++) {
                    JSONObject entry = entries.optJSONObject(i); if (entry == null) continue;
                    String label = entry.optString("label"), packageName = entry.optString("package"), profileLabel = entry.optString("profile_label");
                    View row = ui.actionLink(label + " · " + profileLabel, packageName, () -> {
                        if (!live(owner) || !activity.foreground) return;
                        if (launchReceipt != null) {
                            rowLaunch(source, owner, packageName);
                        }
                        else if (requestedUrl == null) app(source, entry);
                        else linkEditor(source, label, packageName, entry.optString("profile"), requestedUrl);
                    });
                    row.setContentDescription("选择应用：" + label + "，" + packageName + "，" + profileLabel); results.addView(row);
                }
                previous.setEnabled(page > 1); next.setEnabled(nextPage > 0);
            });
        }, "local-app-search").start();
    }

    private void rowLaunch(LocalAgentApps source, DialogUi.Sheet owner, String packageName) {
        long choice = ++operationId;
        prepare(source, owner, packageName, "current", "", Action.OPEN, null,
                prepared -> { if (choice == operationId) confirm(owner, prepared, Action.OPEN); }, () -> {});
    }
    private void app(LocalAgentApps source, JSONObject entry) {
        String label = entry.optString("label"), packageName = entry.optString("package"), profile = entry.optString("profile");
        DialogUi.Sheet sheet = sheet("应用操作", label + " · " + entry.optString("profile_label") + "\n" + packageName);
        boolean[] preparing = {false};
        sheet.content.addView(ui.actionLink("打开应用", "确认目标后交给系统打开", () -> {
            if (preparing[0]) return;
            JSONArray activities = entry.optJSONArray("activities");
            if (!profile.equals("current") && entry.optInt("activities_total", activities == null ? 0 : activities.length()) > 1) {
                chooseActivity(source, entry); return;
            }
            preparing[0] = true; sheet.setError(null);
            prepare(source, sheet, packageName, profile, "", Action.OPEN, null,
                    prepared -> { preparing[0] = false; confirm(sheet, prepared, Action.OPEN); }, () -> preparing[0] = false);
        }));
        if (profile.equals("current")) sheet.content.addView(ui.actionLink("在此应用打开链接", "输入 HTTPS 链接，核对完整目标与网址后再打开", () -> {
            if (!preparing[0]) linkEditor(source, label, packageName, profile, null);
        }));
        sheet.content.addView(ui.actionLink("应用详情", "在系统设置中查看所选资料内的这个应用", () -> {
            if (preparing[0]) return;
            preparing[0] = true; sheet.setError(null);
            prepare(source, sheet, packageName, profile, "", Action.DETAILS, null,
                    prepared -> { preparing[0] = false; confirm(sheet, prepared, Action.DETAILS); }, () -> preparing[0] = false);
        }));
        sheet.content.addView(ui.actionLink("查看应用状态", "查看启用和暂停状态；当前资料另可查看版本和运行时权限", () -> {
            if (preparing[0]) return;
            preparing[0] = true; sheet.setError(null);
            new Thread(() -> {
                String result = null;
                try { result = LocalAgentAppStatus.format(new JSONObject(LocalAgentAppStatus.read(activity, packageName, profile))); }
                catch (Exception unavailable) { /* Fixed local message below, no fallback to another profile. */ }
                String value = result;
                handler.post(() -> {
                    if (!live(sheet)) return;
                    preparing[0] = false;
                    if (!activity.foreground) { sheet.setError("查询已暂停，请回到此页面后重试。"); return; }
                    if (value == null) { sheet.setError("无法读取所选应用的状态，没有查询其他资料中的副本。"); return; }
                    DialogUi.Sheet status = sheet("应用状态", label + " · " + entry.optString("profile_label") + "\n" + packageName);
                    TextView body = ui.label(value); body.setTextIsSelectable(true); status.content.addView(body);
                    status.setSecondary("关闭", status::dismiss); status.show();
                });
            }, "local-app-status").start();
        }));
        if (profile.equals("current") && entry.optBoolean("can_share")) {
            sheet.content.addView(ui.actionLink("分享文字到此应用", "输入文字，预览接收应用后再确认", () -> {
                if (!preparing[0]) shareEditor(source, label, packageName, profile);
            }));
        } else sheet.content.addView(ui.label(profile.equals("current") ? "此应用没有可用的文字接收入口。"
                : "此资料的应用仅支持打开和查看详情。不能从当前资料跨资料分享文字或打开链接，也不会改为打开当前资料中的同名应用。"));
        sheet.setSecondary("返回应用列表", sheet::dismiss); sheet.show();
    }

    private void chooseActivity(LocalAgentApps source, JSONObject entry) {
        DialogUi.Sheet chooser = operationSheet("选择应用入口", entry.optString("label") + " · " + entry.optString("profile_label")
                + "\n" + entry.optString("package") + "\n该资料内有多个入口，请明确选择要打开的一个。");
        boolean[] preparing = {false}; long[] revision = {0}; int[] position = {1, 0};
        TextView count = ui.label("正在读取入口…"); chooser.content.addView(count);
        LinearLayout choices = new LinearLayout(activity); choices.setOrientation(LinearLayout.VERTICAL); chooser.content.addView(choices);
        java.util.function.IntConsumer[] load = new java.util.function.IntConsumer[1];
        Button previous = button("上一页入口", () -> load[0].accept(position[0] - 1));
        Button next = button("下一页入口", () -> load[0].accept(position[1]));
        LinearLayout pages = new LinearLayout(activity);
        pages.addView(previous, new LinearLayout.LayoutParams(0, -2, 1)); pages.addView(next, new LinearLayout.LayoutParams(0, -2, 1)); chooser.content.addView(pages);
        load[0] = page -> {
            if (preparing[0]) return;
            long request = ++revision[0]; previous.setEnabled(false); next.setEnabled(false); choices.removeAllViews();
            chooser.setError(null); count.setText("正在读取入口…");
            new Thread(() -> {
                JSONObject response = null; String error = null;
                try { response = new JSONObject(source.activities(entry.optString("package"), entry.optString("profile"), page)); }
                catch (Exception failure) { error = failure instanceof IllegalArgumentException ? failure.getMessage() : "无法读取所选资料的应用入口，请返回刷新。"; }
                JSONObject found = response; String message = error;
                handler.post(() -> {
                    if (request != revision[0] || !live(chooser)) return;
                    if (found == null) { chooser.setError(message); count.setText("尚未取得应用入口"); return; }
                    position[0] = found.optInt("page", page); position[1] = found.isNull("next_page") ? 0 : found.optInt("next_page");
                    count.setText("共 " + found.optInt("total") + " 个入口 · 第 " + position[0] + " 页");
                    JSONArray activities = found.optJSONArray("activities");
                    for (int i = 0; activities != null && i < activities.length(); i++) {
                        JSONObject target = activities.optJSONObject(i); if (target == null) continue;
                        String component = target.optString("component"), label = target.optString("label");
                        View row = ui.actionLink(label, component, () -> {
                            if (preparing[0]) return;
                            preparing[0] = true; chooser.setError(null);
                            prepare(source, chooser, entry.optString("package"), entry.optString("profile"), component, Action.OPEN, null,
                                    prepared -> { preparing[0] = false; confirm(chooser, prepared, Action.OPEN); }, () -> preparing[0] = false);
                        });
                        row.setContentDescription("选择应用入口：" + label + "，" + component); choices.addView(row);
                    }
                    previous.setEnabled(position[0] > 1); next.setEnabled(position[1] > 0);
                });
            }, "local-app-entries").start();
        };
        chooser.setSecondary("取消", chooser::dismiss); chooser.show(); load[0].accept(1);
    }

    private void shareEditor(LocalAgentApps source, String label, String packageName, String profile) {
        DialogUi.Sheet editor = sheet("分享文字", "接收应用：" + label + "\n" + packageName + "\n不会发送给模型，也不会代你选择联系人或点击接收应用中的发送按钮。");
        EditText text = ui.field("要分享的文字", "", true); text.setContentDescription("要分享的文字");
        editor.content.addView(text);
        editor.content.addView(ui.label("最多 " + LocalAgentApps.MAX_SHARE_CHARS + " 字。超长内容会提示修改，不会截断后分享。你可以在下一步完整预览。"));
        editor.setPrimary("预览分享", () -> {
            String value = text.getText().toString();
            if (value.trim().isEmpty()) { editor.setError("请输入要分享的文字。"); return; }
            editor.setError(null); editor.setBusy(true, "正在检查接收应用…");
            prepare(source, editor, packageName, profile, "", Action.SHARE, value, prepared -> {
                editor.setBusy(false, null); confirm(editor, prepared, Action.SHARE);
            }, () -> editor.setBusy(false, null));
        });
        editor.setSecondary("取消", editor::dismiss); editor.show();
    }

    private void linkEditor(LocalAgentApps source, String label, String packageName, String profile, String initialUrl) {
        if (!profile.equals("current")) return;
        DialogUi.Sheet editor = sheet("在应用中打开链接", "目标应用：" + label + " · 当前资料\n" + packageName
                + "\n仅把你确认的 HTTPS 链接交给此应用。不会代为登录、提交表单或确认后续操作，接收应用可能联网。");
        EditText text = ui.field("要打开的 HTTPS 链接", initialUrl == null ? "" : initialUrl, false);
        text.setContentDescription("要打开的 HTTPS 链接");
        text.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        editor.content.addView(text);
        editor.content.addView(ui.label("最多 " + LocalAgentApps.MAX_URL_CHARS + " 个字符；网址不会被截断或改写。"));
        Runnable preview = () -> {
            String value = text.getText().toString();
            if (value.isEmpty()) { editor.setError("请输入要打开的 HTTPS 链接。"); return; }
            text.setEnabled(false); editor.setError(null); editor.setBusy(true, "正在检查链接入口…");
            prepare(source, editor, packageName, profile, "", Action.LINK, value, prepared -> {
                text.setEnabled(true); editor.setBusy(false, null); confirm(editor, prepared, Action.LINK);
            }, () -> { text.setEnabled(true); editor.setBusy(false, null); });
        };
        editor.setPrimary("预览打开链接", preview);
        editor.setSecondary("取消", editor::dismiss); editor.show();
        if (initialUrl != null) preview.run();
    }

    private enum Action { OPEN, DETAILS, SHARE, LINK }
    private interface PreparedResult { void accept(LocalAgentApps.Prepared prepared); }
    private void prepare(LocalAgentApps source, DialogUi.Sheet owner, String packageName, String profile, String component,
                         Action action, String text, PreparedResult result, Runnable failed) {
        long request = operationId;
        new Thread(() -> {
            LocalAgentApps.Prepared prepared = null; String error = null;
            try { prepared = action == Action.LINK ? source.openLink(packageName, text)
                    : action == Action.SHARE ? source.share(packageName, text, profile)
                    : action == Action.DETAILS ? source.details(packageName, profile, component) : source.launch(packageName, profile, component); }
            catch (Exception failure) { error = failure instanceof IllegalArgumentException ? failure.getMessage()
                    : action == Action.LINK ? "无法检查此应用的 HTTPS 链接入口。没有改用其他应用或资料。"
                    : "无法准备此应用操作；应用可能已停用、移除或不支持接收文字。"; }
            LocalAgentApps.Prepared value = prepared; String message = error;
            handler.post(() -> {
                if (!live(owner)) return;
                if (request != operationId || !activity.foreground) { failed.run(); owner.setError("操作已暂停，请回到此页面后重试。"); return; }
                if (value == null) { failed.run(); owner.setError(message); }
                else result.accept(value);
            });
        }, "local-app-prepare").start();
    }

    private void confirm(DialogUi.Sheet owner, LocalAgentApps.Prepared prepared, Action action) {
        if (!live(owner)) return;
        if (prepared.requiresSelection()) { choosePrepared(owner, prepared, action); return; }
        boolean sharing = action == Action.SHARE, details = action == Action.DETAILS, link = action == Action.LINK;
        DialogUi.Sheet preview = operationSheet(sharing ? "确认分享文字" : details ? "查看应用详情" : link ? "确认打开链接" : "打开应用", "请核对目标应用、所属资料和下方内容，再决定是否交给系统。");
        TextView body = ui.label(prepared.detail); body.setTextIsSelectable(true);
        body.setContentDescription((sharing ? "分享文字预览：" : details ? "应用详情预览：" : link ? "打开链接预览：" : "打开应用预览：") + prepared.detail); preview.content.addView(body);
        if (sharing) {
            preview.content.addView(ui.label("仅交给所选资料中的这个入口处理。接收应用仍可能要求你选择联系人或确认发送，这里不会代为操作。"));
        }
        preview.setPrimary(sharing ? "交给接收应用" : details ? "打开系统应用详情" : link ? "在此应用打开链接" : "打开此应用", () -> {
            if (!activity.foreground || !live(owner)) { preview.setError("请回到原对话后重新确认。"); return; }
            preview.setBusy(true, "正在交给系统…");
            try {
                Consumer<String> completed = launchReceipt;
                prepared.open(activity); close();
                if (completed != null) completed.accept(prepared.acceptedMessage + "\n" + prepared.detail);
                else activity.notice(prepared.acceptedMessage);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                preview.setBusy(false, null); preview.setError("该资料或应用已变化，或系统拒绝此操作。没有改为其他资料，请返回后刷新应用列表。");
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                preview.setBusy(false, null); preview.setError(unavailable.getMessage());
            }
        });
        preview.setSecondary(sharing || link ? "返回编辑" : "取消", preview::dismiss); preview.show();
    }

    private void choosePrepared(DialogUi.Sheet owner, LocalAgentApps.Prepared prepared, Action action) {
        boolean sharing = action == Action.SHARE;
        String title = sharing ? "选择文字接收入口" : action == Action.LINK ? "选择链接打开入口" : "选择应用入口";
        DialogUi.Sheet chooser = operationSheet(title, "此应用有多个入口。只列出刚才所选资料中的入口；选择后还需核对并确认。");
        boolean[] preparing = {false};
        for (LocalAgentApps.Entry entry : prepared.entries) {
            View row = ui.actionLink(entry.label, entry.component, () -> {
                if (preparing[0] || !activity.foreground || !live(owner) || !live(chooser)) return;
                preparing[0] = true; chooser.setError(null);
                new Thread(() -> {
                    LocalAgentApps.Prepared selected = null; String error = null;
                    try { selected = prepared.select(entry.component); }
                    catch (Exception unavailable) { error = unavailable instanceof IllegalArgumentException ? unavailable.getMessage()
                            : "该资料或应用入口已变化，请返回刷新后重试。"; }
                    LocalAgentApps.Prepared result = selected; String failure = error;
                    handler.post(() -> {
                        if (!live(chooser) || !live(owner)) return;
                        preparing[0] = false;
                        if (!activity.foreground) { chooser.dismiss(); return; }
                        if (result == null) { chooser.setError(failure); return; }
                        chooser.dismiss(); confirm(owner, result, action);
                    });
                }, "local-app-select-entry").start();
            });
            row.setContentDescription(title + "：" + entry.label + "，" + entry.component); chooser.content.addView(row);
        }
        chooser.setSecondary("取消", chooser::dismiss); chooser.show();
    }

    private DialogUi.Sheet operationSheet(String title, String description) {
        DialogUi.Sheet sheet = sheet(title, description); operationSheets.add(sheet); return sheet;
    }

    private DialogUi.Sheet sheet(String title, String description) {
        DialogUi.Sheet sheet = ui.create("设备工具", title, description); sheets.add(sheet);
        sheet.dialog.setOnDismissListener(ignored -> {
            sheets.remove(sheet); operationSheets.remove(sheet);
            if (browser == sheet) { browser = null; searchId++; if (delayedSearch != null) handler.removeCallbacks(delayedSearch); delayedSearch = null; }
        });
        return sheet;
    }
    private Button button(String title, Runnable action) { return ChatSurfaceUi.pillButton(activity, AppPalette.read(activity), title, false, false, action); }
    private boolean live(DialogUi.Sheet sheet) { return sheet != null && sheets.contains(sheet) && sheet.dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed(); }
    void pause() {
        operationId++;
        for (DialogUi.Sheet sheet : new ArrayList<>(operationSheets)) sheet.dismiss();
        operationSheets.clear();
    }
    void close() {
        launchReceipt = null;
        pause();
        searchId++; if (delayedSearch != null) handler.removeCallbacks(delayedSearch); delayedSearch = null;
        for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss(); sheets.clear(); browser = null;
    }
}
