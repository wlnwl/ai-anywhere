package local.ai.anywhere;

/** Compatibility facade for the original WeChat-only parser and its regression tests. */
final class WechatMessageRequest {
    static final int MAX_RECIPIENT = WechatMessageAccessibilityService.MAX_RECIPIENT_CHARS;
    static final int MAX_BODY = WechatMessageAccessibilityService.MAX_MESSAGE_CHARS;
    final String recipient, body;
    private WechatMessageRequest(PhoneMessageRequest request) { recipient = request.recipient; body = request.body; }
    static WechatMessageRequest parse(String text) {
        PhoneMessageRequest request = PhoneMessageRequest.parse(text);
        return request != null && (request.appName.equals("微信") || request.appName.equalsIgnoreCase("WeChat")) ? new WechatMessageRequest(request) : null;
    }
    static boolean recognizes(String text) {
        try { return parse(text) != null; } catch (IllegalArgumentException invalid) { return true; }
    }
}
