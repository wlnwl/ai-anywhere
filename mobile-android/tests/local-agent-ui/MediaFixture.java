package local.ai.anywhere.qa;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

/** QA APK only. An independent player process reports actual Android transport callbacks. */
public final class MediaFixture extends Service {
    static final int START = 1, RECEIPT = 2;
    private Messenger receiver;
    private AudioTrack track;
    private MediaSession session;

    @Override public IBinder onBind(Intent intent) {
        return new Messenger(new Handler(Looper.getMainLooper(), msg -> {
            if (msg.what == START && session == null && msg.replyTo != null
                    && getPackageManager().checkSignatures(msg.sendingUid, Process.myUid()) == PackageManager.SIGNATURE_MATCH) {
                receiver = msg.replyTo;
                prepare();
            }
            return true;
        })).getBinder();
    }

    private void prepare() {
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        AudioFormat format = new AudioFormat.Builder().setSampleRate(8000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        track = new AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(format)
                .setBufferSizeInBytes(16000).setTransferMode(AudioTrack.MODE_STATIC).build();
        track.write(new short[8000], 0, 8000);
        track.setLoopPoints(0, 8000, -1);
        session = new MediaSession(this, "AI Anywhere QA player");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { track.play(); state(true); reply("play"); }
            @Override public void onPause() { track.pause(); state(false); reply("pause"); }
            @Override public void onSkipToNext() { reply("next"); }
            @Override public void onSkipToPrevious() { reply("previous"); }
        });
        session.setPlaybackToLocal(attrs);
        session.setActive(true); track.play(); state(true); reply("ready");
    }

    private void state(boolean playing) {
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, 0, playing ? 1f : 0f).build());
    }
    private void reply(String text) {
        Message msg = Message.obtain(null, RECEIPT);
        msg.getData().putString("event", text); msg.getData().putInt("playerPid", Process.myPid());
        try { receiver.send(msg); } catch (RemoteException gone) { stopSelf(); }
    }
    @Override public void onDestroy() {
        if (session != null) session.release();
        if (track != null) track.release();
        super.onDestroy();
    }
}
