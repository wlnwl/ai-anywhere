package local.ai.anywhere;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.CalendarContract.Attendees;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Local post-reschedule SMS composer. No number, attendee or message text goes to a model. */
final class CalendarFollowup {
    private static int nextPermission = 0x7200;
    private final MainActivity activity;
    private final LocalAgentCalendar.Followup task;
    private final BooleanSupplier current;
    private final Consumer<String> done;
    private DialogUi.Sheet sheet;
    private CancellationSignal reading;
    private int permission = -1, handedOff;
    private boolean closed, waitingSms, permissionReturned, readyToShow;
    private List<Recipient> recipients;
    private String smsBody;
    private String lastReturn = "";
    private final java.util.Set<String> opened = new LinkedHashSet<>();

    static final class Recipient {
        final String name, detail;
        final List<String> phones;
        Recipient(String name, String detail, List<String> phones) { this.name = name; this.detail = detail; this.phones = phones; }
    }
    CalendarFollowup(MainActivity activity, LocalAgentCalendar.Followup task, BooleanSupplier current, Consumer<String> done) {
        this.activity = activity; this.task = task; this.current = current; this.done = done; smsBody = task.body;
    }
    void open() {
        if (!valid()) { finish(); return; }
        DialogUi.Sheet view = activity.popupUi.create("系统日历", "日程已改期", task.detail + "\n\n改期回读已核对。短信跟进可选，只有你选择的参会人会进入系统短信草稿；号码和正文不会发送给模型。系统短信仍需你本人点发送。");
        sheet = view;
        view.setPrimary("短信通知参会人", this::permission);
        view.setSecondary("完成", this::finish);
        view.dialog.setOnCancelListener(d -> finish()); view.show();
    }
    private void permission() {
        if (!valid() || !activity.foreground) { finish(); return; }
        if (activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) { load(); return; }
        if (sheet != null) sheet.setError("只匹配这一项日程的参会邮箱与联系人电话号码，不读取短信。你可以拒绝；日程改期已完成，不受影响。");
        permission = nextPermission++; if (nextPermission > 0x72ff) nextPermission = 0x7200;
        try { activity.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, permission); }
        catch (RuntimeException unavailable) { permission = -1; if (sheet != null) sheet.setError("联系人权限申请不可用。可以到系统日历或短信应用自行通知。"); }
    }
    boolean onRequestPermissionsResult(int code) {
        if (code != permission) return false;
        permission = -1;
        if (!valid()) { finish(); return true; }
        if (!activity.foreground) { permissionReturned = true; return true; }
        settlePermission(); return true;
    }
    private void settlePermission() {
        if (activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) load();
        else if (sheet != null) sheet.setError("未获得联系人读取权限，未查找号码，也未打开任何短信。日程改期已完成。");
    }
    private void load() {
        if (!valid() || reading != null) return;
        CancellationSignal cancel = new CancellationSignal(); reading = cancel;
        if (sheet != null) sheet.setBusy(true, "正在匹配这项日程的参会人…");
        new Thread(() -> {
            List<Recipient> result = null; String error = null;
            try {
                verify(cancel);
                result = readRecipients(activity.getContentResolver(), task.event.id, cancel);
            } catch (Exception unavailable) { error = "无法安全匹配参会人：权限可能已变化、日程再次被修改，或服务不可用。未打开短信。"; }
            List<Recipient> ready = result; String failure = error;
            activity.syncHandler.post(() -> {
                if (!valid() || reading != cancel) return;
                reading = null; if (sheet != null) sheet.setBusy(false, "");
                if (failure != null) { if (sheet != null) sheet.setError(failure); return; }
                recipients = ready; if (activity.foreground) showRecipients(); else readyToShow = true;
            });
        }, "calendar-attendee-match").start();
    }
    private void showRecipients() {
        if (!valid()) return;
        dismiss();
        DialogUi.Sheet view = activity.popupUi.create("日程短信跟进", "选择要通知的参会人", "仅显示这项日程的参会记录。按邮箱精确匹配联系人；多个人共用邮箱时不猜选。逐人核对号码和正文，再打开系统短信。" + (lastReturn.isEmpty() ? "" : "\n\n" + lastReturn));
        sheet = view;
        EditText body = activity.popupUi.field("短信正文（仅保存在本次页面）", smsBody, true); body.setMaxLines(8); view.content.addView(body);
        if (recipients == null || recipients.isEmpty()) view.content.addView(activity.popupUi.label("这项日程没有可读取的参会人。可以在系统短信中自行通知。"));
        else for (Recipient recipient : recipients) {
            TextView description = activity.popupUi.label(recipient.name + " · " + recipient.detail); view.content.addView(description);
            for (String phone : recipient.phones) {
                String key = recipient.name + "\n" + phone;
                if (opened.contains(key)) { view.content.addView(activity.popupUi.label(phone + " · 已打开草稿，是否发送请自行核对")); continue; }
                view.content.addView(activity.popupUi.actionLink("通知：" + recipient.name + " · " + phone, "只打开此人的短信草稿，不自动发送", () -> {
                    String text = body.getText().toString();
                    if (text.trim().isEmpty() || text.length() > 2000) { view.setError("短信正文须为 1 至 2000 个字符。"); return; }
                    smsBody = text; preview(recipient, phone, key);
                }));
            }
        }
        view.setSecondary("完成短信跟进", this::finish); view.dialog.setOnCancelListener(d -> finish()); view.show();
    }
    private void preview(Recipient recipient, String phone, String key) {
        if (!valid() || !activity.foreground) return;
        dismiss();
        DialogUi.Sheet view = activity.popupUi.create("日程短信跟进", "核对短信收件人与正文", "接收人：" + recipient.name + "\n号码：" + phone + "\n\n" + smsBody + "\n\n这里只打开系统短信编辑页；发送及可能的资费由你在短信应用确认。");
        sheet = view;
        view.setPrimary("打开此人的短信草稿", () -> handoff(phone, key));
        view.setSecondary("返回参会人", this::showRecipients); view.dialog.setOnCancelListener(d -> finish()); view.show();
    }
    private void handoff(String phone, String key) {
        if (!valid() || !activity.foreground || reading != null || opened.contains(key)) return;
        CancellationSignal cancel = new CancellationSignal(); reading = cancel;
        if (sheet != null) sheet.setBusy(true, "正在核对日程仍未变化…");
        new Thread(() -> {
            boolean unchanged;
            try { verify(cancel); unchanged = true; } catch (Exception changed) { unchanged = false; }
            final boolean ready = unchanged;
            activity.syncHandler.post(() -> {
                if (!valid() || reading != cancel) return;
                reading = null; if (sheet != null) sheet.setBusy(false, "");
                if (!ready || !activity.foreground) { if (sheet != null) sheet.setError("日程或当前页面已变化，未打开短信。请核对后重新发起。"); return; }
                try {
                    activity.startActivity(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)).putExtra("sms_body", smsBody));
                    opened.add(key); handedOff++; waitingSms = true; dismiss();
                } catch (ActivityNotFoundException | SecurityException unavailable) { if (sheet != null) sheet.setError("系统没有可用的短信应用，未发送任何消息。"); }
            });
        }, "calendar-followup-check").start();
    }
    void resume() {
        if (!valid()) { close(); return; }
        if (permissionReturned) { permissionReturned = false; settlePermission(); }
        if (readyToShow && activity.foreground) { readyToShow = false; showRecipients(); }
        if (waitingSms && activity.foreground) { waitingSms = false; lastReturn = "已从短信应用返回。这里只能确认打开过草稿，不能确认是否发送。"; showRecipients(); }
    }
    private void verify(CancellationSignal signal) throws Exception {
        LocalAgentRunner.Cancellation cancellation = new LocalAgentRunner.Cancellation() {
            public boolean isCancelled() { return signal.isCanceled(); }
            public void throwIfCancelled() throws java.io.InterruptedIOException { if (isCancelled()) throw new java.io.InterruptedIOException(); }
            public void onCancel(Runnable hook) { signal.setOnCancelListener(hook == null ? null : hook::run); }
        };
        LocalAgentCalendar.Event now = new LocalAgentCalendar.AndroidStore(activity.getContentResolver()).event(task.event.id, cancellation);
        if (!task.event.same(now)) throw new IllegalStateException("Calendar changed");
    }
    private boolean valid() { return !closed && current.getAsBoolean() && !activity.isFinishing() && !activity.isDestroyed(); }
    private void finish() {
        if (closed) return;
        String status = handedOff == 0 ? "日程改期已完成；未打开参会人短信草稿。" : "日程改期已完成；用户逐项确认后，已将 " + handedOff + " 份短信草稿交给系统。无法确认用户是否实际发送，收件人与正文未交给模型。";
        dispose(); done.accept(status);
    }
    void close() { if (closed) return; dispose(); done.accept("日程改期已完成；本机短信跟进已结束，不能确认任何短信实际发送。"); }
    private void dispose() { closed = true; permission = -1; if (reading != null) reading.cancel(); reading = null; dismiss(); recipients = null; smsBody = ""; }
    private void dismiss() { if (sheet != null) { sheet.dialog.setOnCancelListener(null); sheet.dismiss(); sheet = null; } }

    static List<Recipient> readRecipients(ContentResolver resolver, long event, CancellationSignal signal) {
        List<Recipient> results = new ArrayList<>();
        try (Cursor rows = resolver.query(Attendees.CONTENT_URI, new String[]{Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL},
                Attendees.EVENT_ID + "=?", new String[]{Long.toString(event)}, null, signal)) {
            if (rows == null) throw new IllegalStateException("No attendee provider");
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            int scanned = 0;
            while (rows.moveToNext()) {
                signal.throwIfCanceled();
                if (++scanned > 60 || results.size() >= 30) { results.add(new Recipient("其余参会人", "本次最多检查 60 条记录、列出 30 位，请在系统日历核对其余记录", new ArrayList<>())); break; }
                String name = clean(rows.getString(0)), email = rows.getString(1);
                if (email == null || email.isEmpty() || email.length() > 254 || !email.contains("@")) { results.add(new Recipient(name, "没有可用于精确匹配的参会邮箱", new ArrayList<>())); continue; }
                if (!seen.add(email.toLowerCase(java.util.Locale.ROOT))) continue;
                LinkedHashMap<Long,String> contacts = new LinkedHashMap<>();
                try (Cursor matched = resolver.query(Email.CONTENT_URI, new String[]{Email.CONTACT_ID, Email.DISPLAY_NAME}, Email.ADDRESS + "=? COLLATE NOCASE", new String[]{email}, null, signal)) {
                    if (matched == null) throw new IllegalStateException("No contact provider");
                    int checked=0;
                    while (matched.moveToNext() && contacts.size() < 2) {
                        if (++checked > 16) { contacts.clear(); break; }
                        contacts.put(matched.getLong(0), clean(matched.getString(1)));
                    }
                }
                if (contacts.size() != 1) { results.add(new Recipient(name, contacts.isEmpty() ? "未匹配到联系人" : "同一邮箱匹配到多位联系人，未猜选号码", new ArrayList<>())); continue; }
                long contact = contacts.keySet().iterator().next();
                LinkedHashSet<String> numbers = new LinkedHashSet<>();
                try (Cursor phones = resolver.query(Phone.CONTENT_URI, new String[]{Phone.NUMBER}, Phone.CONTACT_ID + "=?", new String[]{Long.toString(contact)}, null, signal)) {
                    if (phones == null) throw new IllegalStateException("No phone provider");
                    int checked=0;
                    while (phones.moveToNext() && numbers.size() < 8 && ++checked <= 20) { String phone = number(phones.getString(0)); if (phone != null) numbers.add(phone); }
                }
                String label = name.equals("未命名参会人") ? contacts.get(contact) : name;
                results.add(new Recipient(label, numbers.isEmpty() ? "联系人未提供可用电话号码" : "按这项日程的参会邮箱精确匹配；请选择号码", new ArrayList<>(numbers)));
            }
        }
        return results;
    }
    static String number(String raw) {
        if (raw == null || raw.length() > 64) return null;
        String value = raw.replaceAll("[ ()-]", "");
        return value.matches("\\+?[0-9]{3,20}") ? value : null;
    }
    static boolean requested(String text) {
        if (text == null || !text.contains("短信") || !(text.contains("参会") || text.contains("与会"))) return false;
        return !(text.contains("不要") || text.contains("不用") || text.contains("无需") || text.contains("别发"))
                && (text.contains("改") || text.contains("调整") || text.contains("会议") || text.contains("日程"));
    }
    private static String clean(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "未命名参会人";
        String value = raw.replaceAll("[\\p{Cc}\\p{Cf}]", " "); return value.substring(0, Math.min(value.length(), 100));
    }
}
