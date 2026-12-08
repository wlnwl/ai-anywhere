package local.ai.anywhere;

import android.content.ContentUris;
import android.content.Intent;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;

final class LocalAgentOrganizer {
    static Intent eventDraft() {
        return new Intent(Intent.ACTION_INSERT)
                .setDataAndType(CalendarContract.Events.CONTENT_URI, "vnd.android.cursor.dir/event");
    }

    static Intent viewDate(LocalDate date) {
        long noon = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        Uri timeUri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build();
        return new Intent(Intent.ACTION_VIEW).setDataAndType(ContentUris.withAppendedId(timeUri, noon), "time/epoch");
    }

    static Intent weekdayAlarm(String time, String label) {
        int minutes = LocalAgentToolCatalog.alarmMinutes(time);
        ArrayList<Integer> weekdays = new ArrayList<>(Arrays.asList(
                Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY));
        return alarm(minutes, label, weekdays);
    }

    static Intent alarm(int minutes, String label, ArrayList<Integer> weekdays) {
        return new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, minutes / 60)
                .putExtra(AlarmClock.EXTRA_MINUTES, minutes % 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, weekdays);
    }

    static Intent allDay(String title, LocalDate first, LocalDate last, String location, String description) {
        if (last.isBefore(first)) throw new IllegalArgumentException("结束日期应在开始日期当天或之后。");
        long start = first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long end = last.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        return eventDraft()
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, location)
                .putExtra(CalendarContract.Events.DESCRIPTION, description)
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
    }
}
