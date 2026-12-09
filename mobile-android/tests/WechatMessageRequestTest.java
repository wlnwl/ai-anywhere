package local.ai.anywhere;

public final class WechatMessageRequestTest {
    private static int checks;
    public static void main(String[] args) {
        expect("张三", "我六点到", "给张三发微信说我六点到");
        expect("张三", "我六点到", "请帮我给张三发微信说我六点到");
        expect("张三", "我六点到", "给 张三 发微信：我六点到");
        expect("张三", "我六点到", "用微信给张三发消息说我六点到");
        expect("张三", "我六点到", "请用微信给张三发信息：我六点到");
        expect("Alice Smith", "See you at 6:00.", "给 Alice Smith 发微信说See you at 6:00.");
        expect("张三", "  第一行\n第二行\t \n", "给张三发微信说  第一行\n第二行\t \n");
        expect("张三", "今天见 😊", "给张三发微信内容是：今天见 😊");
        for (String prefix : new String[]{"/手机任务 ", "/Mika ", " /mIkA　"})
            expect("张三", "我六点到  \n", prefix + "给张三发微信说我六点到  \n");
        for (String text : new String[]{null, "", "帮我分析手机", "我六点到", "不要给张三发微信说我六点到",
                "怎么给张三发微信说我六点到", "写一个给张三发微信说我六点到的例子", "他说给张三发微信说我六点到",
                "给张三发短信说我六点到", "给张三发邮件说我六点到", "```\n给张三发微信说我六点到\n```",
                "先查位置，然后给张三发微信说我六点到", "/手机任务自动 给张三发微信说我六点到"})
            check(WechatMessageRequest.parse(text) == null && !WechatMessageRequest.recognizes(text), "unrelated or quoted text cannot authorize a send");
        for (String text : new String[]{"给张三发微信", "给张三发微信说", "给张三发微信说　 ",
                "给张三发微信说hello\u0000world", "给张三发微信说\u202eevil", "给张…发微信说ok", "给张...发微信说ok",
                "给张\t三发微信说ok", "给张\u200b三发微信说ok", "给" + repeat('名', 81) + "发微信说ok",
                "给张三发微信说" + repeat('字', 2001)}) {
            boolean rejected = false;
            try { WechatMessageRequest.parse(text); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "invalid explicit request stops before any execution");
            check(WechatMessageRequest.recognizes(text), "invalid explicit request also cannot be forwarded to a model or queue");
        }
        expect(repeat('名',80), repeat('字',2000), "给"+repeat('名',80)+"发微信说"+repeat('字',2000));
        System.out.println("WechatMessageRequestTest: " + checks + " checks passed (pure parsing only; no app or message operations)");
    }
    private static void expect(String name, String body, String text) {
        WechatMessageRequest request = WechatMessageRequest.parse(text);
        check(request != null && request.recipient.equals(name), "recipient is explicit and preserved");
        check(request.body.equals(body), "message content is unchanged including punctuation and whitespace");
        check(WechatMessageRequest.recognizes(text), "shared guard recognizes the human request");
    }
    private static String repeat(char value,int count) { char[] chars=new char[count]; java.util.Arrays.fill(chars,value); return new String(chars); }
    private static void check(boolean value,String message) { if(!value)throw new AssertionError(message); checks++; }
}
