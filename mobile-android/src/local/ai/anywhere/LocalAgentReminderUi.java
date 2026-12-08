package local.ai.anywhere;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.widget.EditText;
import java.util.Calendar;
import java.util.List;

final class LocalAgentReminderUi {
    static final int NOTIFICATION_REQUEST = 0x2721;
    private final MainActivity activity;
    LocalAgentReminderUi(MainActivity activity) { this.activity = activity; }

    void open() {
        DialogUi.Sheet sheet = activity.popupUi.create("设备工具", "本机提醒", "提醒保存在这部手机。省电模式下，系统可能延迟通知。");
        List<LocalAgentReminders.Entry> entries = LocalAgentReminders.list(activity);
        if (entries.isEmpty()) sheet.content.addView(activity.popupUi.label("还没有待办提醒。"));
        for (LocalAgentReminders.Entry entry : entries) {
            sheet.content.addView(activity.popupUi.actionLink(entry.title, entry.when(), () ->
                new AlertDialog.Builder(activity).setTitle("取消这条提醒？").setMessage(entry.title + "\n" + entry.when())
                        .setNegativeButton("保留", null).setPositiveButton("取消提醒", (d,w) -> {
                            LocalAgentReminders.remove(activity, entry.id); sheet.dismiss(); open();
                        }).show()));
        }
        if (LocalAgentReminders.notificationsEnabled(activity)) sheet.setPrimary("新建提醒", () -> { sheet.dismiss(); prompt(); });
        else sheet.setPrimary("开启提醒通知", () -> {
            sheet.dismiss();
            if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    && (!activity.getPreferences(0).getBoolean("localReminderPermissionAsked",false)
                    || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                activity.getPreferences(0).edit().putBoolean("localReminderPermissionAsked",true).apply();
                activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
            } else activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
        });
        sheet.setSecondary("关闭", sheet::dismiss);
        sheet.show();
    }

    private void prompt() {
        DialogUi.Sheet sheet = activity.popupUi.create("本机提醒","新建提醒","输入提醒内容，再选日期和时间。");
        EditText title = activity.popupUi.field("提醒内容", "", false);
        sheet.content.addView(title);
        sheet.setPrimary("选择时间", () -> {
            String text = title.getText().toString().trim();
            if (text.isEmpty() || text.length() > 200) { sheet.setError("提醒内容须为 1–200 字。"); return; }
            Calendar when = Calendar.getInstance();
            when.add(Calendar.MINUTE, 5);
            DatePickerDialog dates = new DatePickerDialog(activity, (v,y,m,d) -> {
                when.set(y,m,d);
                new TimePickerDialog(activity, (view,h,min) -> {
                    when.set(Calendar.HOUR_OF_DAY,h); when.set(Calendar.MINUTE,min);
                    when.set(Calendar.SECOND,0); when.set(Calendar.MILLISECOND,0);
                    try { LocalAgentReminders.add(activity,text,when.getTimeInMillis()); sheet.dismiss(); open(); }
                    catch (IllegalArgumentException | IllegalStateException failure) { sheet.setError(failure.getMessage()); }
                },when.get(Calendar.HOUR_OF_DAY),when.get(Calendar.MINUTE),true).show();
            },when.get(Calendar.YEAR),when.get(Calendar.MONTH),when.get(Calendar.DAY_OF_MONTH));
            dates.getDatePicker().setMinDate(System.currentTimeMillis());
            dates.show();
        });
        sheet.setSecondary("关闭",sheet::dismiss);
        sheet.show();
    }
}
