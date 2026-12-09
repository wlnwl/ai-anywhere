package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/** SAF uploads/exports and confirmed bounded HTTPS downloads. Never exposes cookies to a model. */
final class ResearchBrowserFiles {
    private static int nextCode = 0x3400;
    private static final Map<Integer, ResearchBrowserFiles> pending = new HashMap<>();
    private final MainActivity activity;
    private final BooleanSupplier current;
    private final Consumer<String> status;
    private int request = -1;
    private ValueCallback<Uri[]> upload;
    private String uploadPage;
    private WebView uploadWeb;
    private String downloadUrl, cookie, userAgent, export;
    private volatile boolean cancelled;
    private volatile HttpsURLConnection connection;
    private Thread transfer;
    private AlertDialog prompt;
    ResearchBrowserFiles(MainActivity activity, BooleanSupplier current, Consumer<String> status) { this.activity = activity; this.current = current; this.status = status; }
    static boolean result(MainActivity activity, int code, int result, Intent data) {
        ResearchBrowserFiles owner = pending.get(code);
        if (owner == null || owner.activity != activity) return false;
        pending.remove(code); owner.request = -1; owner.result(result, data); return true;
    }
    boolean upload(WebView web, ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (!current.getAsBoolean() || !ResearchSources.https(web.getUrl()) || request != -1 || transfer != null) { callback.onReceiveValue(null); return true; }
        upload = callback; uploadPage = web.getUrl(); uploadWeb = web;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        String[] accept = params.getAcceptTypes();
        if (accept != null && accept.length > 0) {
            java.util.ArrayList<String> valid = new java.util.ArrayList<>();
            for (String mime : accept) if (mime != null && mime.matches("[A-Za-z0-9!#$&^_.+-]+/(?:[A-Za-z0-9!#$&^_.+-]+|\\*)")) valid.add(mime);
            if (!valid.isEmpty()) pick.putExtra(Intent.EXTRA_MIME_TYPES, valid.toArray(new String[0]));
        }
        prompt = new AlertDialog.Builder(activity).setTitle("选择网页上传文件？").setMessage("目标网页：" + Uri.parse(uploadPage).getHost() + "\n\n下一步由你在系统文件选择器选择一个文件。所选文件会交给这个网页，网页可能立即上传；不会交给聊天模型。")
                .setNegativeButton("取消", (d,w) -> cancelUpload()).setPositiveButton("选择文件", (d,w) -> pick(pick)).create();
        prompt.setOnCancelListener(d -> cancelUpload()); prompt.show(); return true;
    }
    void download(String url, String agent, String disposition, String mime, long length) {
        if (!ResearchSources.https(url)) { status.accept("只支持 HTTPS 文件下载，当前链接未交给其他应用。"); return; }
        if (request != -1 || transfer != null) { status.accept("请先完成或取消当前文件操作。"); return; }
        if (length > 50L * 1024 * 1024) { status.accept("本次下载最多 50 MiB，请改用网站提供的其他下载方式。"); return; }
        String name = android.webkit.URLUtil.guessFileName(url, disposition, mime).replaceAll("[\\p{Cntrl}/\\\\]", "_");
        if (name.length() > 160) name = name.substring(0, 160);
        final String fileName = name;
        prompt = new AlertDialog.Builder(activity).setTitle("下载网页文件？")
                .setMessage("文件：" + fileName + "\n来源：" + url + "\n\n选择保存位置后开始下载，最多 50 MiB。保留本网站登录会话；跨网站重定向不会携带登录 Cookie。不会自动打开或安装文件。")
                .setNegativeButton("取消", null).setPositiveButton("选择保存位置", (d,w) -> {
                    if (!current.getAsBoolean()) return;
                    downloadUrl = url; userAgent = agent; cookie = CookieManager.getInstance().getCookie(url); export = null;
                    pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime != null && mime.contains("/") ? mime : "application/octet-stream").putExtra(Intent.EXTRA_TITLE, fileName));
                }).create(); prompt.show();
    }
    void export(String text) {
        if (request != -1 || transfer != null) { status.accept("请先完成或取消当前文件操作。"); return; }
        export = text; downloadUrl = null; cookie = null;
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/markdown").putExtra(Intent.EXTRA_TITLE, "研究资料.md"));
    }
    private void pick(Intent intent) {
        if (!current.getAsBoolean()) { cancelUpload(); return; }
        request = nextCode++; if (nextCode > 0x37ff) nextCode = 0x3400; pending.put(request, this);
        try { activity.startActivityForResult(intent, request); }
        catch (ActivityNotFoundException | SecurityException unavailable) { pending.remove(request); request = -1; cancelUpload(); status.accept("系统文件选择器不可用。"); }
    }
    private void result(int result, Intent data) {
        Uri uri = data == null ? null : data.getData();
        if (!current.getAsBoolean() || result != Activity.RESULT_OK || uri == null || !"content".equals(uri.getScheme()) || (data.getClipData() != null && data.getClipData().getItemCount() > 1)) { cancelUpload(); clearPending(); return; }
        if (upload != null) {
            ValueCallback<Uri[]> ready = upload; upload = null;
            boolean same = uploadWeb != null && uploadPage.equals(uploadWeb.getUrl()); uploadWeb = null; uploadPage = null;
            ready.onReceiveValue(same ? new Uri[]{uri} : null); return;
        }
        final String url = downloadUrl, text = export, auth = cookie, agent = userAgent;
        clearPending(); cancelled = false; status.accept(text == null ? "正在下载…关闭浏览器可取消。" : "正在导出所选资料…");
        transfer = new Thread(() -> {
            boolean complete = false;
            try (OutputStream output = activity.getContentResolver().openOutputStream(uri, "w")) {
                if (output == null) throw new java.io.IOException();
                if (text != null) output.write(text.getBytes(StandardCharsets.UTF_8));
                else {
                    String at = url;
                    for (int redirects = 0; ; redirects++) {
                        if (cancelled) throw new java.io.InterruptedIOException();
                        HttpsURLConnection http = (HttpsURLConnection)new URL(at).openConnection(); connection = http;
                        http.setInstanceFollowRedirects(false); http.setConnectTimeout(20000); http.setReadTimeout(20000);
                        if (agent != null && !agent.contains("\n") && !agent.contains("\r")) http.setRequestProperty("User-Agent", agent);
                        if (auth != null && ResearchSources.sameOrigin(url, at)) http.setRequestProperty("Cookie", auth);
                        int code = http.getResponseCode();
                        if (code >= 300 && code <= 399) {
                            String location = http.getHeaderField("Location");
                            if (redirects >= 5 || location == null) throw new java.io.IOException();
                            String next = new URL(new URL(at), location).toString();
                            if (!ResearchSources.https(next)) throw new java.io.IOException(); http.disconnect(); at = next; continue;
                        }
                        if (code != 200 || http.getContentLengthLong() > 50L * 1024 * 1024) throw new java.io.IOException();
                        try (InputStream input = http.getInputStream()) {
                            byte[] bytes = new byte[16384]; long total = 0; int count;
                            while ((count = input.read(bytes)) != -1) { if (cancelled || (total += count) > 50L * 1024 * 1024) throw new java.io.InterruptedIOException(); output.write(bytes, 0, count); }
                        }
                        break;
                    }
                }
                if (cancelled) throw new java.io.InterruptedIOException(); output.flush(); complete = true;
            } catch (java.io.IOException | RuntimeException failure) { /* Only a fixed message reaches UI; URLs/cookies/errors are not logged. */ }
            finally {
                HttpsURLConnection http = connection; connection = null; if (http != null) http.disconnect();
                if (!complete) { try { DocumentsContract.deleteDocument(activity.getContentResolver(), uri); } catch (Exception ignored) { } }
            }
            final boolean saved = complete;
            // Document providers may revoke access or throw even after a successful save.
            // The optional PDF hint must not turn that saved download into a UI crash.
            final boolean pdf = saved && !cancelled && pdfDownload(url, () -> activity.getContentResolver().getType(uri));
            activity.syncHandler.post(() -> { transfer = null; if (!cancelled && current.getAsBoolean() && pdf) {
                prompt = new AlertDialog.Builder(activity).setTitle("论文 PDF 已保存").setPositiveButton("翻译成中文",(d,w)-> {
                    if (!cancelled && current.getAsBoolean()) activity.workspaces.paper.fromDownload(uri);
                }).setNegativeButton("完成",null).show();
            }
            if (current.getAsBoolean()) status.accept(saved ? "已保存到你选择的文件位置。" : "文件操作未完成；已尝试删除本次未完成文件，请在保存位置核对后重试。"); });
        }, "research-file-transfer"); transfer.start();
    }
    static boolean pdfDownload(String url, java.util.function.Supplier<String> mime) {
        if (url == null) return false;
        if (url.toLowerCase(java.util.Locale.ROOT).matches(".*\\.pdf(?:[?#].*)?$")) return true;
        try { return "application/pdf".equals(mime.get()); }
        catch (RuntimeException unavailable) { return false; }
    }
    private void cancelUpload() { if (upload != null) { ValueCallback<Uri[]> callback = upload; upload = null; callback.onReceiveValue(null); } uploadWeb = null; uploadPage = null; }
    void navigation() {
        if (upload == null) return;
        if (request != -1) { pending.remove(request); request = -1; }
        cancelUpload(); if (prompt != null) prompt.dismiss();
    }
    private void clearPending() { downloadUrl = null; cookie = null; userAgent = null; export = null; }
    void close() {
        cancelled = true; if (request != -1) pending.remove(request); request = -1; cancelUpload(); clearPending();
        if (prompt != null) { prompt.dismiss(); prompt = null; }
        HttpsURLConnection http = connection; if (http != null) new Thread(http::disconnect, "research-cancel").start();
        if (transfer != null) transfer.interrupt();
    }
}
