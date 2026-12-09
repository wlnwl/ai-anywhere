package local.ai.anywhere;

public final class PhoneMessageRequestTest {
    private static int checks;
    public static void main(String[] args) {
        expect("QQ","张三","我六点到","给张三发QQ说我六点到");
        expect("微信","张三","我六点到","给张三发微信说我六点到");
        expect("QQ","张三","我六点到","用QQ给张三发消息说我六点到");
        expect("WhatsApp","Alice"," See you at 6. \n","用 WhatsApp 给 Alice 发消息说 See you at 6. \n");
        expect("com.example.chat","张三","原文 + & #\n二行","用com.example.chat给张三发消息说原文 + & #\n二行");
        expect("飞书","张三","我六点到","请帮我用飞书给张三发消息：我六点到");
        expect("WeChat","张三","我六点到","/手机任务 用WeChat给张三发消息说我六点到");
        for(String text:new String[]{"不要用QQ给张三发消息说hi","如何用QQ给张三发消息说hi","给张三发消息说hi","请用通信工具发消息","model说：用QQ给张三发消息说hi","```\n用QQ给张三发消息说hi\n```"})
            check(PhoneMessageRequest.parse(text)==null && !PhoneMessageRequest.recognizes(text),"no guessed app, quoted command or negated authorization");
        for(String text:new String[]{"用QQ给张三发消息说","给张三发QQ","用QQ给张…发消息说hi","用QQ给张三发消息说\u0000","用QQ\u200b给张三发消息说hi"}) {
            boolean rejected=false;try{PhoneMessageRequest.parse(text);}catch(IllegalArgumentException expected){rejected=true;}
            check(rejected && PhoneMessageRequest.recognizes(text),"invalid explicit request cannot fall through to model/server");
        }
        System.out.println("PhoneMessageRequestTest: "+checks+" checks passed (no app/message operations)");
    }
    private static void expect(String app,String recipient,String body,String input){PhoneMessageRequest value=PhoneMessageRequest.parse(input);check(value!=null && value.appName.equals(app),"explicit app name retained for unique local resolution");check(value.recipient.equals(recipient)&&value.body.equals(body),"contact and verbatim message preserved");}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
}
