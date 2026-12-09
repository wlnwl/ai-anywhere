package local.ai.anywhere;

import android.content.Intent;
import android.provider.AlarmClock;
import android.provider.Settings;
import java.util.Locale;

/** Public Android destinations offered by the chat tool and the device settings menu. */
enum LocalAgentSystemScreen {
    SETTINGS("系统设置首页", Settings.ACTION_SETTINGS),
    WIFI("Wi-Fi", Settings.ACTION_WIFI_SETTINGS),
    BLUETOOTH("蓝牙", Settings.ACTION_BLUETOOTH_SETTINGS),
    DISPLAY("显示", Settings.ACTION_DISPLAY_SETTINGS),
    STORAGE("存储空间", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
    BATTERY("电池用量", Intent.ACTION_POWER_USAGE_SUMMARY),
    SOUND("声音", Settings.ACTION_SOUND_SETTINGS),
    BATTERY_SAVER("省电模式", Settings.ACTION_BATTERY_SAVER_SETTINGS),
    APPS("应用管理", Settings.ACTION_APPLICATION_SETTINGS),
    DATE_TIME("日期和时间", Settings.ACTION_DATE_SETTINGS),
    LANGUAGE("系统语言", Settings.ACTION_LOCALE_SETTINGS),
    DEVICE_INFO("关于手机", Settings.ACTION_DEVICE_INFO_SETTINGS),
    LOCATION("位置信息", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
    ACCESSIBILITY("无障碍", Settings.ACTION_ACCESSIBILITY_SETTINGS),
    ALARMS("系统闹钟", AlarmClock.ACTION_SHOW_ALARMS),
    CALENDAR("系统日历", Intent.ACTION_MAIN),
    NETWORK("系统网络设置", null);

    final String label;
    private final String action;

    LocalAgentSystemScreen(String label, String action) { this.label = label; this.action = action; }
    private String key() { return name().toLowerCase(Locale.ROOT); }

    static String[] keys() {
        LocalAgentSystemScreen[] screens = values();
        String[] keys = new String[screens.length];
        for (int i = 0; i < screens.length; i++) keys[i] = screens[i].key();
        return keys;
    }

    static LocalAgentSystemScreen from(String key) {
        for (LocalAgentSystemScreen screen : values()) if (screen.key().equals(key)) return screen;
        throw new IllegalArgumentException("未知的系统页面");
    }

    Intent intent() {
        if (this == NETWORK) throw new IllegalStateException("网络面板需要根据设备选择入口");
        Intent intent = new Intent(action);
        return this == CALENDAR ? intent.addCategory(Intent.CATEGORY_APP_CALENDAR) : intent;
    }
}
