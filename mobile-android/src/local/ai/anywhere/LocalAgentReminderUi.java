package local.ai.anywhere;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

final class LocalAgentReminderUi {
    static final int NOTIFICATION_REQUEST = 0x2721;
    private final MainActivity activity;
    LocalAgentReminderUi(MainActivity activity) { this.activity = activity; }

    void open() {
        DialogUi.Sheet sheet = activity.popupUi.create("设备工具", "本机提醒", "可安排一次、每天、工作日或每周通知。周期采用保存的时区；省电模式可能延迟，错过多轮只补一条。");
        List<LocalAgentReminders.Entry> entries;
        try { entries = LocalAgentReminders.list(activity); }
        catch (IllegalStateException error) {
            sheet.setError(error.getMessage()); sheet.setSecondary("关闭",sheet::dismiss); sheet.show(); return;
        }
        if (entries.isEmpty()) sheet.content.addView(activity.popupUi.label("还没有待办提醒。"));
        for (LocalAgentReminders.Entry entry : entries) {
            sheet.content.addView(activity.popupUi.actionLink(entry.title, entry.when(), () ->
                new AlertDialog.Builder(activity).setTitle(entry.title).setMessage(entry.when())
                        .setNegativeButton("返回", null).setNeutralButton("调整提醒", (d,w) -> { sheet.dismiss(); prompt(entry); })
                        .setPositiveButton("取消提醒", (d,w) -> {
                            try { LocalAgentReminders.remove(activity, entry.id); sheet.dismiss(); open(); }
                            catch (IllegalStateException error) { sheet.setError(error.getMessage()); }
                        }).show()));
        }
        if (LocalAgentReminders.notificationsEnabled(activity)) sheet.setPrimary("新建提醒", () -> { sheet.dismiss(); prompt(null); });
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

    private void prompt(LocalAgentReminders.Entry existing) {
        LocalAgentReminderPlan original = existing == null ? null : existing.plan;
        DialogUi.Sheet sheet = activity.popupUi.create("本机提醒", original == null ? "新建提醒" : "调整提醒",
                "只发送本机通知，不启动后台 Agent。夏令时缺失的钟点顺延，重复出现的钟点只提醒一次。跨时区旅行时仍使用这里保存的时区。");
        EditText title = activity.popupUi.field("提醒内容", original == null ? "" : original.title, false);
        sheet.content.addView(title);
        String[] rules = {"once","daily","weekdays","weekly"};
        Spinner repeat = spinner(new String[]{"仅一次","每天","周一至周五","每周"});
        sheet.content.addView(activity.popupUi.label("重复方式")); sheet.content.addView(repeat);
        ZonedDateTime initial = Instant.ofEpochMilli(original == null ? System.currentTimeMillis() + 300_000L : original.at).atZone(ZoneId.systemDefault());
        LocalDate[] date = {initial.toLocalDate()};
        LocalTime[] time = {original != null && !"once".equals(original.repeat) ? LocalTime.parse(original.clock) : initial.toLocalTime().withSecond(0).withNano(0)};
        Button dateButton = new Button(activity), timeButton = new Button(activity);
        dateButton.setAllCaps(false); timeButton.setAllCaps(false);
        sheet.content.addView(dateButton); sheet.content.addView(timeButton);
        EditText zone = activity.popupUi.field("固定时区，例如 Asia/Shanghai", original != null && !original.zone.isEmpty() ? original.zone : ZoneId.systemDefault().getId(), false);
        sheet.content.addView(zone);
        Spinner weekday = spinner(new String[]{"周一","周二","周三","周四","周五","周六","周日"});
        weekday.setSelection(original != null && original.weekday > 0 ? original.weekday - 1 : initial.getDayOfWeek().getValue() - 1);
        sheet.content.addView(weekday);
        TextView preview = activity.popupUi.label(""); sheet.content.addView(preview);
        Runnable refresh = () -> {
            String rule = rules[repeat.getSelectedItemPosition()];
            dateButton.setText("日期：" + date[0]); timeButton.setText("时间：" + time[0]);
            dateButton.setVisibility("once".equals(rule) ? View.VISIBLE : View.GONE);
            zone.setVisibility("once".equals(rule) ? View.GONE : View.VISIBLE);
            weekday.setVisibility("weekly".equals(rule) ? View.VISIBLE : View.GONE);
            try {
                LocalAgentReminderPlan plan = plan(original, title.getText().toString().isEmpty() ? "提醒" : title.getText().toString(), rule, date[0], time[0], zone.getText().toString().trim(), weekday.getSelectedItemPosition()+1);
                preview.setText("下一次：" + plan.when());
            } catch (IllegalArgumentException error) { preview.setText(error.getMessage()); }
        };
        dateButton.setOnClickListener(button -> new DatePickerDialog(activity,(view,y,m,d) -> {
            date[0] = LocalDate.of(y,m+1,d); refresh.run();
        },date[0].getYear(),date[0].getMonthValue()-1,date[0].getDayOfMonth()).show());
        timeButton.setOnClickListener(button -> new TimePickerDialog(activity,(view,h,m) -> {
            time[0] = LocalTime.of(h,m); refresh.run();
        },time[0].getHour(),time[0].getMinute(),true).show());
        AdapterView.OnItemSelectedListener selected = new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> view, View child, int position, long id) { refresh.run(); }
            public void onNothingSelected(AdapterView<?> view) {}
        };
        repeat.setOnItemSelectedListener(selected); weekday.setOnItemSelectedListener(selected);
        zone.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) { refresh.run(); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        if (original != null) for (int i = 0; i < rules.length; i++) if (rules[i].equals(original.repeat)) repeat.setSelection(i);
        refresh.run();
        sheet.setPrimary("保存提醒", () -> {
            try {
                LocalAgentReminderPlan updated = plan(original, title.getText().toString(), rules[repeat.getSelectedItemPosition()], date[0], time[0], zone.getText().toString().trim(), weekday.getSelectedItemPosition()+1);
                LocalAgentReminders.save(activity,updated,original); sheet.dismiss(); open();
            } catch (IllegalArgumentException | IllegalStateException error) { sheet.setError(error.getMessage()); }
        });
        sheet.setSecondary("关闭",sheet::dismiss);
        sheet.show();
    }
    private Spinner spinner(String[] choices) {
        Spinner spinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); spinner.setAdapter(adapter); return spinner;
    }
    private static LocalAgentReminderPlan plan(LocalAgentReminderPlan old, String title, String rule, LocalDate date, LocalTime time, String zone, int weekday) {
        String id = old == null ? UUID.randomUUID().toString() : old.id;
        if ("once".equals(rule)) return LocalAgentReminderPlan.once(id,title,date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        return LocalAgentReminderPlan.recurring(id,title,rule,time.toString(),zone,"weekly".equals(rule) ? weekday : 0,System.currentTimeMillis());
    }
}
