package local.ai.anywhere;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.widget.TimePicker;
import java.time.LocalDate;
import java.time.LocalTime;

final class LocalAgentOrganizerUi {
    private final MainActivity activity;
    LocalAgentOrganizerUi(MainActivity activity) { this.activity=activity; }
    void open() {
        DialogUi.Sheet sheet=activity.popupUi.create("设备工具","时钟与日历","选择要在系统应用里完成的操作。");
        sheet.content.addView(activity.popupUi.actionLink("工作日闹钟","选择时间，交给系统时钟设置周一至周五的闹钟",() -> {
            sheet.dismiss(); LocalTime now=LocalTime.now();
            new android.app.TimePickerDialog(activity,(TimePicker picker,int h,int m) -> {
                String time=String.format(java.util.Locale.ROOT,"%02d:%02d",h,m);
                launch(LocalAgentOrganizer.weekdayAlarm(time,"工作日闹钟"));
            },now.getHour(),now.getMinute(),true).show();
        }));
        sheet.content.addView(activity.popupUi.actionLink("新建全天日程","选择日期，在系统日历核对并保存草稿",() -> {
            sheet.dismiss();
            DialogUi.Sheet draft=activity.popupUi.create("时钟与日历","全天日程","填写标题后选择日期。");
            android.widget.EditText title=activity.popupUi.field("标题","",false); draft.content.addView(title);
            draft.setPrimary("选择日期",() -> {
                String value=title.getText().toString().trim();
                if(value.isEmpty() || value.length()>200) { draft.setError("请输入 1 至 200 字的标题。"); return; }
                LocalDate now=LocalDate.now();
                new android.app.DatePickerDialog(activity,(v,y,m,d) -> {
                    LocalDate selected=LocalDate.of(y,m+1,d); draft.dismiss();
                    launch(LocalAgentOrganizer.allDay(value,selected,selected,"",""));
                },now.getYear(),now.getMonthValue()-1,now.getDayOfMonth()).show();
            });
            draft.setSecondary("取消",draft::dismiss); draft.show();
        }));
        sheet.content.addView(activity.popupUi.actionLink("打开系统闹钟","在系统时钟查看和编辑",() -> { sheet.dismiss(); launch(new Intent(AlarmClock.ACTION_SHOW_ALARMS)); }));
        sheet.content.addView(activity.popupUi.actionLink("查看日历日期","选择系统日历要显示的日期",() -> {
            sheet.dismiss(); LocalDate now=LocalDate.now();
            new android.app.DatePickerDialog(activity,(v,y,m,day) -> launch(LocalAgentOrganizer.viewDate(LocalDate.of(y,m+1,day))),
                    now.getYear(),now.getMonthValue()-1,now.getDayOfMonth()).show();
        }));
        if (!OrganizerAccessibility.available()) {
            sheet.content.addView(activity.popupUi.actionLink("开启时钟操作","允许 AI Anywhere 切换系统时钟标签和读取可见闹钟时间",() -> {
                sheet.dismiss(); launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }));
        } else {
            for (OrganizerAccessibility.Action action:OrganizerAccessibility.Action.values()) {
                String label=action==OrganizerAccessibility.Action.LIST ? action.title : "切换至"+action.title;
                sheet.content.addView(activity.popupUi.actionLink(label,"在系统时钟操作并带回结果",() -> {
                    sheet.dismiss(); OrganizerAccessibility.start(activity,action,this::showResult);
                }));
            }
        }
        sheet.setSecondary("关闭",sheet::dismiss); sheet.show();
    }
    private void showResult(String text) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        DialogUi.Sheet result=activity.popupUi.create("时钟与日历","时钟结果",text);
        result.setPrimary("返回时钟与日历",() -> { result.dismiss(); open(); });
        result.setSecondary("关闭",result::dismiss); result.show();
    }
    private void launch(Intent intent) {
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException error) { activity.notice("这台手机上没有可用的系统应用处理此操作。"); }
    }
}
