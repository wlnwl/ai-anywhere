package local.ai.anywhere;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.speech.RecognizerIntent;
import java.util.ArrayList;
import java.util.function.Consumer;

/** System speech input and Android's share sheet both produce editable local drafts. */
final class LocalAgentInputs {
    private static final int RECOGNIZE = 0x2720;
    private final MainActivity activity;
    private Consumer<String> pending;

    LocalAgentInputs(MainActivity activity) { this.activity = activity; }

    void voice(Consumer<String> draft) {
        if (pending != null) return;
        pending = draft;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "为手机 Agent 输入消息");
        try { activity.startActivityForResult(intent, RECOGNIZE); }
        catch (ActivityNotFoundException | SecurityException error) {
            pending = null;
            activity.notice("系统语音输入不可用，可用键盘输入。");
        }
    }

    boolean result(int code, int status, Intent data) {
        if (code != RECOGNIZE) return false;
        Consumer<String> draft = pending;
        pending = null;
        if (draft == null || status != Activity.RESULT_OK || data == null) return true;
        ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (results != null && !results.isEmpty() && results.get(0) != null) draft.accept(results.get(0));
        return true;
    }

    static String sharedText(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction()) || !"text/plain".equals(intent.getType())) return null;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text == null || text.length() == 0) return null;
        return text.toString();
    }
}
