package local.ai.anywhere;

/** Independently enabled service; idle scope is this app, active scope is one human-named app. */
public final class ChatMessageAccessibilityService extends WechatMessageAccessibilityService {
    @Override protected boolean generalMessages() { return true; }
}
