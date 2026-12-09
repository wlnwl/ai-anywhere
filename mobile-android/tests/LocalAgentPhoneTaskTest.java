package local.ai.anywhere;

import java.util.Objects;

public final class LocalAgentPhoneTaskTest {
    private static int checks;
    public static void main(String[] args) {
        equal("查手机内存", LocalAgentPhoneTask.goal("/手机任务 查手机内存"));
        equal("打开日历", LocalAgentPhoneTask.goal(" /mIkA　打开日历 "));
        equal("", LocalAgentPhoneTask.goal("/手机任务"));
        equal(null, LocalAgentPhoneTask.goal("他说 /手机任务 倒计时5分钟"));
        equal(null, LocalAgentPhoneTask.goal("/MikaPlus 查手机内存"));
        equal("逐行比较\nA 与 B", LocalAgentPhoneTask.goal("/手机任务 逐行比较\nA 与 B"));
        equal("微信", LocalAgentPhoneTask.appName("请打开微信。"));
        equal("AI Anywhere", LocalAgentPhoneTask.appName("打开应用 AI Anywhere"));
        equal(null, LocalAgentPhoneTask.appName("打开微信，然后写摘要"));
        equal(null, LocalAgentPhoneTask.appName("打开微信并查看日程"));
        equal(null, LocalAgentPhoneTask.appName("请解释打开微信的流程"));
        equal(300, PhoneClockSpec.parse("倒计时 5 分钟").amount);
        equal("07:30", PhoneClockSpec.parse("闹钟 7：30").time());
        equal(PhoneClockSpec.Action.SHOW, PhoneClockSpec.parse("查看闹钟").action);
        equal(null, PhoneClockSpec.parse("明天上午有空时帮我设个闹钟"));
        equal(null, PhoneClockSpec.parse("工作日07:30闹钟"));
        equal(null, PhoneClockSpec.parse("倒计时99999小时"));
        equal(PhoneChatDiagnostics.Kind.MEMORY, PhoneChatDiagnostics.match("查手机内存"));
        equal(null, PhoneChatDiagnostics.match("不要查手机内存"));
        System.out.println("LocalAgentPhoneTaskTest: " + checks + " checks passed");
    }
    private static void equal(Object expected, Object actual) {
        checks++;
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
