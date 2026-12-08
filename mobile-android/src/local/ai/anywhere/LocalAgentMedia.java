package local.ai.anywhere;

import android.content.Context;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;

/** Uses the same Android media controls as headset buttons. No player-specific access is needed. */
final class LocalAgentMedia {
    enum Command {
        PLAY("继续播放", KeyEvent.KEYCODE_MEDIA_PLAY),
        PAUSE("暂停播放", KeyEvent.KEYCODE_MEDIA_PAUSE),
        NEXT("下一首", KeyEvent.KEYCODE_MEDIA_NEXT),
        PREVIOUS("上一首", KeyEvent.KEYCODE_MEDIA_PREVIOUS);

        final String label;
        final int key;
        Command(String label, int key) { this.label = label; this.key = key; }
    }

    static String status(Context context) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null) return "系统音频服务不可用。";
        int volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return (audio.isMusicActive() ? "系统检测到媒体音频正在播放。" : "采样时系统没有检测到活跃的媒体音频。")
                + " 媒体音量 " + volume + "/" + maximum + "。";
    }

    static String dispatch(Context context, Command command) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null) return "系统音频服务不可用。";
        long downTime = SystemClock.uptimeMillis();
        try {
            audio.dispatchMediaKeyEvent(new KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, command.key, 0));
            audio.dispatchMediaKeyEvent(new KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, command.key, 0));
        } catch (SecurityException restricted) {
            return "系统拒绝了媒体按键请求。";
        }
        return "已向 Android 发送「" + command.label + "」媒体按键。播放器是否处理取决于当前媒体会话。";
    }

    static void show(MainActivity activity) {
        DialogUi.Sheet sheet = activity.popupUi.create("设备工具", "媒体播放", "");
        android.widget.TextView sample = activity.popupUi.label(status(activity));
        sheet.content.addView(sample);
        for (Command command : Command.values()) {
            sheet.content.addView(activity.popupUi.actionLink(command.label, null,
                    () -> sample.setText(dispatch(activity, command))));
        }
        sheet.setPrimary("刷新播放状态", () -> sample.setText(status(activity)));
        sheet.setSecondary("关闭", sheet::dismiss);
        sheet.show();
    }
}
