package local.ai.anywhere;

import android.os.Bundle;
import android.service.voice.VoiceInteractionService;
import android.service.voice.VoiceInteractionSession;

public final class AssistVoiceService extends VoiceInteractionService {
    private static AssistVoiceService current;
    @Override public void onReady() { super.onReady(); current = this; }
    @Override public void onShutdown() { if (current == this) current = null; super.onShutdown(); }
    static boolean showAssistant() {
        if (current == null) return false;
        try { current.showSession(new Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST); return true; }
        catch (IllegalStateException unavailable) { return false; }
    }
}
