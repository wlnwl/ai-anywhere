package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import org.json.JSONArray;
import org.json.JSONObject;

/** Fresh isolated-emulator acceptance. No relay, configured provider, Mika or application task. */
public final class LocalAgentUiSmoke extends Instrumentation {
    private String stage = "emulator_guard";
    private int assertions;
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Android SDK"), "isolated emulator required");
            Activity activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            require(!(Boolean) field(activity, "ready") && ((String) field(activity, "server")).isEmpty(), "fresh unconnected install required");
            Object local = field(activity, "localAgentUi");
            Object credentials = field(local, "credentials");
            require(method(credentials, "load").invoke(credentials) == null, "no real model configuration permitted");
            stage = "open_from_unconnected_home";
            ui(() -> {
                View entry = find(activity.getWindow().getDecorView(), "打开手机 Agent，无需连接电脑");
                require(entry != null && entry.isEnabled(), "offline entry visible"); entry.performClick(); return null;
            });
            Object chat = local;
            require(((Dialog) field(chat, "dialog")).isShowing(), "local chat opened");
            ui(() -> {
                View newChat = find(((Dialog) field(chat, "dialog")).getWindow().getDecorView(), "新建");
                require(newChat != null, "new local chat control present"); newChat.performClick(); return null;
            });
            stage = "real_local_memory_without_model";
            ui(() -> {
                ((EditText) field(chat, "input")).setText("这台手机还剩多少内存");
                ((View) field(chat, "send")).performClick(); return null;
            });
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> (Boolean) field(chat, "running")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            waitForIdleSync();
            require(!(Boolean) field(chat, "running"), "sample finished");
            JSONArray transcript = (JSONArray) field(chat, "transcript");
            JSONObject reply = transcript.getJSONObject(transcript.length() - 1);
            require("assistant".equals(reply.getString("role")) && reply.getString("text").contains("运行内存：可用") && reply.getString("text").contains("GiB"), "actual device memory result rendered");
            require(((JSONArray) field(chat, "history")).length() == 2, "sample pair becomes local history");
            require(((EditText) field(chat, "input")).getText().toString().isEmpty(), "submitted draft cleared once");
            String savedId = (String) field(chat, "sessionId");
            stage = "reopen_persistent_conversation";
            ui(() -> { method(chat, "close").invoke(chat); return null; });
            Constructor<?> constructor = chat.getClass().getDeclaredConstructor(activity.getClass()); constructor.setAccessible(true);
            Object reopened = constructor.newInstance(activity);
            Field owner = activity.getClass().getDeclaredField("localAgentUi"); owner.setAccessible(true); owner.set(activity, reopened);
            ui(() -> { method(reopened, "open").invoke(reopened); return null; });
            require(savedId.equals(field(reopened, "sessionId")), "same local chat reopened");
            require(((JSONArray) field(reopened, "transcript")).length() == transcript.length(), "local messages restored");
            stage = "configuration_required_keeps_draft";
            ui(() -> {
                ((EditText) field(reopened, "input")).setText("帮我解释一下递归");
                ((View) field(reopened, "send")).performClick(); return null;
            });
            require(!(Boolean) field(reopened, "running"), "unconfigured free chat starts no runner");
            require("帮我解释一下递归".equals(((EditText) field(reopened, "input")).getText().toString()), "configuration prompt keeps draft");
            require(method(credentials, "load").invoke(credentials) == null, "opening form does not save credentials");
            stage = "share_draft_isolated_from_existing_chat";
            ui(() -> { method(reopened, "openWithDraft", String.class).invoke(reopened, "这是分享过来的文字"); return null; });
            require(!savedId.equals(field(reopened, "sessionId")), "sharing opens a distinct local chat");
            require("这是分享过来的文字".equals(((EditText) field(reopened, "input")).getText().toString()), "shared text remains editable");
            require(((JSONArray) field(reopened, "transcript")).length() == 0 && !(Boolean) field(reopened, "running"), "share never automatically sends");
            SharedPreferences prefs = activity.getSharedPreferences("local_agent_chats", 0);
            require("帮我解释一下递归".equals(new JSONObject(prefs.getString("chat:" + savedId, "{}")).getString("draft")), "previous draft retained");
            stage = "native_provider_settings_and_keystore";
            String[] labels = {"OpenAI 兼容", "OpenAI Responses", "Anthropic 原生", "Gemini 原生"};
            String[] providers = {"OPENAI_COMPATIBLE", "OPENAI_RESPONSES", "ANTHROPIC", "GEMINI"};
            String[] endpoints = {"https://openai-qa.invalid/v1", "https://responses-qa.invalid/v1", "https://anthropic-qa.invalid/v1", "https://generativelanguage.googleapis.com"};
            for (int i = 0; i < labels.length; i++) {
                final int choice = i;
                ui(() -> {
                    method(reopened, "openModelSettings").invoke(reopened);
                    java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                    Object sheet = sheets.get(sheets.size() - 1);
                    Dialog settings = (Dialog) field(sheet, "dialog");
                    View decor = settings.getWindow().getDecorView();
                    View provider = find(decor, labels[choice]); require(provider != null, "explicit provider choice visible"); provider.performClick();
                    java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(decor, inputs);
                    require(inputs.size() == 3, "native model configuration fields");
                    inputs.get(0).setText(endpoints[choice]); inputs.get(1).setText("qa-model"); inputs.get(2).setText("qa-fake-key-never-sent");
                    find(decor, "保存模型").performClick();
                    require(!settings.isShowing(), "native provider save succeeded"); return null;
                });
                Object saved = method(credentials, "load").invoke(credentials);
                require(providers[i].equals(field(saved, "provider").toString()), "selected protocol persisted");
                require("qa-fake-key-never-sent".equals(field(saved, "apiKey")), "Android Keystore decrypts saved test key");
                require(field(saved, "endpoint").toString().startsWith(endpoints[i]), "endpoint normalized without redirecting provider");
            }
            ui(() -> {
                method(reopened, "openModelSettings").invoke(reopened);
                java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                Dialog settings = (Dialog) field(sheets.get(sheets.size()-1), "dialog");
                View clear = findPrefix(settings.getWindow().getDecorView(), "清除模型凭据");
                require(clear != null, "clear credentials control visible"); clear.performClick(); return null;
            });
            require(method(credentials, "load").invoke(credentials) == null, "test credentials removed through native action");
            stage = "visible_browser_entry_and_http_rejection";
            ui(() -> {
                View entry = find(((Dialog) field(reopened, "dialog")).getWindow().getDecorView(), "设备工具");
                require(entry != null, "device tools entry visible"); entry.performClick();
                java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                Dialog tools = (Dialog) field(sheets.get(sheets.size()-1), "dialog");
                View browser = findPrefix(tools.getWindow().getDecorView(), "浏览网页");
                require(browser != null, "visible browser action exists"); browser.performClick(); return null;
            });
            require(awaitNode("带回聊天") != null && awaitNode("书签") != null, "browser shows explicit return and bookmarks actions");
            AccessibilityNodeInfo address = awaitNode("网址或必应搜索词");
            require(address != null, "browser address input visible");
            Bundle value = new Bundle(); value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "http://fixture.invalid/");
            require(address.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value), "address entered through native field");
            require(awaitNode("打开").performAction(AccessibilityNodeInfo.ACTION_CLICK), "open action clicked");
            require(awaitNode("请输入完整的 HTTPS 地址。") != null, "non-HTTPS navigation rejected before loading");
            require(awaitNode("关闭").performAction(AccessibilityNodeInfo.ACTION_CLICK), "browser closed by user control");
            waitForIdleSync();
            require("这是分享过来的文字".equals(((EditText) field(reopened, "input")).getText().toString()), "opening browser does not replace current draft");
            stage = "native_encrypted_memory_and_explicit_selection";
            verifyMemory(activity, reopened, prefs);
            stage = "actual_image_read_to_draft_no_network";
            verifyImage(activity, reopened, prefs);
            stage = "actual_two_page_pdf_preview_and_manual_draft";
            verifyPdf(activity, reopened, prefs);
            ui(() -> { method(reopened, "close").invoke(reopened); return null; });
            report.putBoolean("ok", true); report.putInt("assertions", assertions);
            report.putString("scope", "offline UI; memory sample; four protocols/Keystore; encrypted memory; own PNG/PDF actual decode/preview; invalid endpoint failure retry; no remote model/task success");
            finish(Activity.RESULT_OK, report);
        } catch (Throwable failure) {
            report.putBoolean("ok", false); report.putString("stage", stage);
            report.putString("error", failure.getClass().getSimpleName()); report.putInt("assertions", assertions);
            finish(Activity.RESULT_CANCELED, report);
        }
    }
    private void verifyMemory(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        Object memoryUi = field(local, "memory");
        String title = "UI QA 记忆 " + SystemClock.uptimeMillis();
        String body = "QA_ONLY_PRIVATE_MEMORY_CONTENT";
        ui(() -> {
            View entry = find(((Dialog) field(local, "dialog")).getWindow().getDecorView(), "记忆与资料");
            require(entry != null, "native personal memory entry visible"); entry.performClick();
            View manager = findPrefix(latest(memoryUi).getWindow().getDecorView(), "管理记忆与资料");
            require(manager != null, "memory manager reachable from current chat"); manager.performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "添加记忆或资料").performClick();
            java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(latest(memoryUi).getWindow().getDecorView(), inputs);
            require(inputs.size() == 2, "native memory title and content inputs");
            inputs.get(0).setText(title); inputs.get(1).setText(body);
            find(latest(memoryUi).getWindow().getDecorView(), "保存到本机").performClick();
            require(findPrefix(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title) != null, "memory saved through native editor");
            require(((java.util.Set<?>) field(local, "selectedMemory")).isEmpty(), "saving memory does not select or send it");
            find(latest(memoryUi).getWindow().getDecorView(), "返回选择").performClick();
            View choose = find(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title);
            require(choose != null, "saved memory offered for explicit selection"); choose.performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "用于当前对话").performClick(); return null;
        });
        java.util.Set<?> selected = (java.util.Set<?>) field(local, "selectedMemory");
        require(selected.size() == 1, "explicit selection applies to current chat");
        JSONObject persisted = new JSONObject(prefs.getString("chat:" + field(local, "sessionId"), "{}"));
        require(persisted.getJSONArray("memory").length() == 1 && !persisted.toString().contains(body), "chat persists memory ID without decrypted content");
        byte[] encrypted = java.nio.file.Files.readAllBytes(new java.io.File(activity.getFilesDir(), "local-agent-memory/memory.bin").toPath());
        String storage = new String(encrypted, java.nio.charset.StandardCharsets.ISO_8859_1);
        require(!storage.contains(title) && !storage.contains(body), "actual Android Keystore file contains no plaintext title or body");
        Object library = field(memoryUi, "memory");
        String id = selected.iterator().next().toString();
        require(method(library, "context", java.util.Set.class).invoke(library, selected).toString().contains(body), "selected content decrypts through production context method");
        ui(() -> {
            method(memoryUi, "openManager").invoke(memoryUi);
            findPrefix(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title).performClick();
            findPrefix(latest(memoryUi).getWindow().getDecorView(), "忘记这条内容").performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "忘记").performClick();
            method(memoryUi, "close").invoke(memoryUi); return null;
        });
        require(method(library, "context", java.util.Set.class).invoke(library, java.util.Collections.singleton(id)).toString().isEmpty(), "forget action excludes selected deleted memory on next request");
        require(!(Boolean) field(local, "running"), "memory management sends no model request");
    }
    private void verifyImage(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        ContentValues details = new ContentValues();
        details.put(MediaStore.Images.Media.DISPLAY_NAME, "local-agent-ui-qa-" + SystemClock.uptimeMillis() + ".png");
        details.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        details.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AIAnywhereQa");
        details.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = activity.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, details);
        require(uri != null, "only a newly generated MediaStore test item created");
        try {
            Bitmap original = Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888); original.eraseColor(Color.rgb(24, 128, 64));
            try (java.io.OutputStream output = activity.getContentResolver().openOutputStream(uri)) {
                require(original.compress(Bitmap.CompressFormat.PNG, 100, output), "generated test PNG written");
            } finally { original.recycle(); }
            ContentValues published = new ContentValues(); published.put(MediaStore.Images.Media.IS_PENDING, 0);
            activity.getContentResolver().update(uri, published, null, null);
            ui(() -> {
                Field owner = local.getClass().getDeclaredField("imagePickerSession"); owner.setAccessible(true); owner.set(local, field(local, "sessionId"));
                require((Boolean) method(local, "onActivityResult", int.class, int.class, Intent.class)
                        .invoke(local, 0x2731, Activity.RESULT_OK, new Intent().setData(uri)), "image picker result routed to local chat"); return null;
            });
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> field(local, "imageRead")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            waitForIdleSync();
            Object selected = field(local, "selectedImage"); require(selected != null, "real content URI decoded into image draft");
            byte[] jpeg = (byte[]) field(selected, "jpeg");
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            require(bounds.outWidth == 1600 && bounds.outHeight == 800 && "image/jpeg".equals(bounds.outMimeType), "real PNG converted to bounded JPEG");
            require(jpeg.length <= 2 * 1024 * 1024, "output obeys image byte limit");
            require(((View) field(local, "imageRow")).getVisibility() == View.VISIBLE, "native preview visible before sending");
            require(!(Boolean) field(local, "running"), "selecting an image does not send it");
            String encoded = java.util.Base64.getEncoder().encodeToString(jpeg);
            require(!prefs.getString("chat:" + field(local, "sessionId"), "{}").contains(encoded), "unsent image bytes absent from persisted chat");
            java.io.File[] leftovers = activity.getCacheDir().listFiles((dir, name) -> name.startsWith("local-agent-photo-"));
            require(leftovers != null && leftovers.length == 0, "temporary source image cleaned after decode");
            ui(() -> {
                method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2731, Activity.RESULT_CANCELED, null);
                require(field(local, "selectedImage") == selected, "canceling picker keeps prior image draft");
                View remove = find(((Dialog) field(local, "dialog")).getWindow().getDecorView(), "移除图片");
                require(remove != null, "native image remove action visible"); remove.performClick(); return null;
            });
            require(field(local, "selectedImage") == null && ((View) field(local, "imageRow")).getVisibility() == View.GONE, "remove action discards image and preview");
            stage = "real_invalid_endpoint_failure_preserves_only_unchanged_draft";
            ui(() -> {
                Field owner = local.getClass().getDeclaredField("imagePickerSession"); owner.setAccessible(true); owner.set(local, field(local, "sessionId"));
                method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2731, Activity.RESULT_OK, new Intent().setData(uri)); return null;
            });
            deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> field(local, "imageRead")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            verifyImageFailure(local);
        } finally {
            require(activity.getContentResolver().delete(uri, null, null) == 1, "own generated MediaStore item cleaned");
        }
    }
    private void verifyImageFailure(Object local) throws Exception {
        Object originalImage = field(local, "selectedImage");
        require(originalImage != null, "actual image available for failure retry check");
        ui(() -> {
            method(local, "openModelSettings").invoke(local);
            Dialog settings = latest(local); View decor = settings.getWindow().getDecorView();
            find(decor, "OpenAI 兼容").performClick();
            java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(decor, inputs);
            inputs.get(0).setText("https://local-agent-ui-failure.invalid/v1");
            inputs.get(1).setText("qa-no-service"); inputs.get(2).setText("qa-fake-key-never-sent");
            find(decor, "保存模型").performClick();
            ((EditText) field(local, "input")).setText("请描述这张测试图片");
            ((View) field(local, "send")).performClick(); return null;
        });
        waitForFailure(local);
        require(field(local, "selectedImage") == originalImage, "actual failed request restores same in-memory image");
        require("请描述这张测试图片".equals(((EditText) field(local, "input")).getText().toString()), "actual failed request restores original text");
        int afterFirst = ((JSONArray) field(local, "transcript")).length();
        SystemClock.sleep(150); waitForIdleSync();
        require(((JSONArray) field(local, "transcript")).length() == afterFirst, "failure callback records result once");
        ui(() -> {
            ((View) field(local, "send")).performClick();
            ((EditText) field(local, "input")).setText("这是一份新的未发送草稿"); return null;
        });
        waitForFailure(local);
        require("这是一份新的未发送草稿".equals(((EditText) field(local, "input")).getText().toString()), "late failure keeps newly edited draft");
        require(field(local, "selectedImage") == null, "late failure does not insert old image into new draft");
        ui(() -> {
            method(local, "openModelSettings").invoke(local);
            findPrefix(latest(local).getWindow().getDecorView(), "清除模型凭据").performClick(); return null;
        });
        require(method(field(local, "credentials"), "load").invoke(field(local, "credentials")) == null, "failure fixture credentials cleared");
    }
    private void waitForFailure(Object local) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 30000;
        while (ui(() -> (Boolean) field(local, "running")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync();
        require(!(Boolean) field(local, "running"), "reserved invalid endpoint finishes with failure");
        JSONArray transcript = (JSONArray) field(local, "transcript");
        require("error".equals(transcript.getJSONObject(transcript.length()-1).optString("role")), "production failure rendered in conversation");
    }
    private void verifyPdf(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        String draft = ((EditText) field(local, "input")).getText().toString();
        ui(() -> {
            method(local, "openTools").invoke(local);
            View entry = findPrefix(latest(local).getWindow().getDecorView(), "阅读 PDF");
            require(entry != null, "native PDF action visible"); entry.performClick(); return null;
        });
        SystemClock.sleep(250);
        require(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK), "system PDF picker canceled through Back");
        long deadline = SystemClock.uptimeMillis() + 4000;
        while (!(Boolean) field(activity, "foreground") && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync();
        require((Boolean) field(activity, "foreground"), "chat foreground after PDF picker cancel");
        require(draft.equals(((EditText) field(local, "input")).getText().toString()), "PDF picker cancel leaves draft unchanged");
        ContentValues details = new ContentValues();
        details.put(MediaStore.Downloads.DISPLAY_NAME, "local-agent-ui-qa-" + SystemClock.uptimeMillis() + ".pdf");
        details.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
        details.put(MediaStore.Downloads.RELATIVE_PATH, "Download/AIAnywhereQa");
        details.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details);
        require(uri != null, "only self-generated test PDF created");
        try {
            android.graphics.pdf.PdfDocument source = new android.graphics.pdf.PdfDocument();
            try {
                android.graphics.pdf.PdfDocument.Page first = source.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(800, 600, 1).create());
                first.getCanvas().drawColor(Color.WHITE); android.graphics.Paint paint = new android.graphics.Paint(); paint.setColor(Color.BLACK); paint.setTextSize(36);
                first.getCanvas().drawText("AI Anywhere generated QA page one", 30, 70, paint); source.finishPage(first);
                android.graphics.pdf.PdfDocument.Page second = source.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(800, 600, 2).create());
                Bitmap scanned = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888); scanned.eraseColor(Color.rgb(25, 60, 220));
                second.getCanvas().drawBitmap(scanned, null, new android.graphics.Rect(0, 0, 800, 600), null);
                source.finishPage(second); scanned.recycle();
                try (java.io.OutputStream output = activity.getContentResolver().openOutputStream(uri)) { source.writeTo(output); }
            } finally { source.close(); }
            ContentValues published = new ContentValues(); published.put(MediaStore.Downloads.IS_PENDING, 0); activity.getContentResolver().update(uri, published, null, null);
            Object pdf = field(local, "pdf");
            ui(() -> {
                Field picking = pdf.getClass().getDeclaredField("picking"); picking.setAccessible(true); picking.set(pdf, true);
                require((Boolean) method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2732, Activity.RESULT_OK, new Intent().setData(uri)), "accepted test PDF routed through production activity result"); return null;
            });
            waitForPdf(pdf);
            require((Integer) field(field(pdf, "document"), "pageCount") == 2, "actual PdfRenderer recognizes both pages");
            require((Integer) field(pdf, "currentPage") == 0 && field(pdf, "rendered") != null, "first page preview rendered");
            require(field(local, "selectedImage") == null && !(Boolean) field(local, "running"), "preview alone neither attaches nor sends");
            ui(() -> { ((View) field(pdf, "next")).performClick(); return null; });
            waitForPdf(pdf);
            require((Integer) field(pdf, "currentPage") == 1, "next action renders second page");
            Object rendered = field(pdf, "rendered"); byte[] jpeg = (byte[]) field(rendered, "jpeg");
            Bitmap page = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length); int center = page.getPixel(page.getWidth()/2, page.getHeight()/2); page.recycle();
            require(Color.blue(center) > Color.red(center) + 100, "image-only PDF page actually rendered to JPEG");
            ui(() -> {
                Dialog preview = (Dialog) field(field(pdf, "sheet"), "dialog");
                find(preview.getWindow().getDecorView(), "将此页加入草稿").performClick(); return null;
            });
            require(field(local, "selectedImage") == rendered && field(pdf, "document") == null, "explicit approval transfers chosen page and closes source");
            require(draft.equals(((EditText) field(local, "input")).getText().toString()) && !(Boolean) field(local, "running"), "chosen PDF page preserves existing text and stays unsent");
            require(!prefs.getString("chat:" + field(local, "sessionId"), "{}").contains(java.util.Base64.getEncoder().encodeToString(jpeg)), "PDF page image bytes absent from persisted chat");
            java.io.File[] leftovers = activity.getCacheDir().listFiles((dir, name) -> name.startsWith("local-agent-pdf-"));
            require(leftovers != null && leftovers.length == 0, "PDF temporary source deleted after accepting page");
        } finally { require(activity.getContentResolver().delete(uri, null, null) == 1, "own test PDF cleaned"); }
    }
    private void waitForPdf(Object pdf) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (ui(() -> field(pdf, "task")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync(); require(field(pdf, "task") == null && field(pdf, "rendered") != null, "PDF render completed successfully");
    }
    private static Dialog latest(Object owner) throws Exception {
        java.util.List<?> sheets = (java.util.List<?>) field(owner, "sheets");
        return (Dialog) field(sheets.get(sheets.size()-1), "dialog");
    }
    private void require(boolean value, String why) { if (!value) throw new IllegalStateException(why); assertions++; }
    private static Object field(Object object, String name) throws Exception { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object); }
    private static Method method(Object object, String name, Class<?>... args) throws Exception { Method method = object.getClass().getDeclaredMethod(name, args); method.setAccessible(true); return method; }
    private <T> T ui(Callable<T> action) throws Exception {
        Object[] value = new Object[1]; Exception[] error = new Exception[1];
        runOnMainSync(() -> { try { value[0] = action.call(); } catch (Exception failure) { error[0] = failure; } });
        if (error[0] != null) throw error[0];
        @SuppressWarnings("unchecked") T result = (T) value[0]; return result;
    }
    private static View find(View view, String label) {
        if (view.getContentDescription() != null && label.contentEquals(view.getContentDescription())) return view;
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View child = find(((ViewGroup) view).getChildAt(i), label); if (child != null) return child;
        }
        return null;
    }
    private static View findPrefix(View view, String label) {
        if (view.getContentDescription() != null && view.getContentDescription().toString().startsWith(label) && view.isClickable()) return view;
        if (view instanceof ViewGroup) for (int i=0;i<((ViewGroup)view).getChildCount();i++) {
            View match=findPrefix(((ViewGroup)view).getChildAt(i),label);if(match!=null)return match;
        }
        return null;
    }
    private static void edits(View view, java.util.List<EditText> result) {
        if(view instanceof EditText)result.add((EditText)view);
        else if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)edits(((ViewGroup)view).getChildAt(i),result);
    }
    private AccessibilityNodeInfo awaitNode(String label) {
        for(int attempt=0;attempt<20;attempt++) {
            AccessibilityNodeInfo node=findNode(getUiAutomation().getRootInActiveWindow(),label);
            if(node!=null)return node;
            SystemClock.sleep(100);
        }
        return null;
    }
    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node,String label) {
        if(node==null)return null;
        if((node.getText()!=null&&label.contentEquals(node.getText()))
                ||(node.getContentDescription()!=null&&label.contentEquals(node.getContentDescription()))
                ||(node.getHintText()!=null&&label.contentEquals(node.getHintText())))return node;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo match=findNode(node.getChild(i),label);if(match!=null)return match;}
        return null;
    }
}
