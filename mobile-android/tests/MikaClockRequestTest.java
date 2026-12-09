package local.ai.anywhere;

import java.util.Objects;

public final class MikaClockRequestTest {
    private static int checks;

    public static void main(String[] args) {
        expect(MikaClockRequest.SHOW, "/Mika 查看闹钟", "/mika 查看闹钟列表。", "/Mika 打开时钟并查看闹钟");
        expect("在系统时钟中设置 600 秒倒计时。", "/Mika 倒计时 10 分钟", "/MIKA 设置一个10分钟的倒计时。");
        expect("在系统时钟中设置 1 秒倒计时。", "/Mika 请帮我设个1秒倒计时");
        expect("在系统时钟中设置 86400 秒倒计时。", "/Mika 24小时倒计时", "/Mika 倒计时 1440 分钟", "/Mika 倒计时86400秒");
        expect("在系统时钟中设置一个本地时间 07:30 的一次性闹钟。", "/Mika 闹钟 07:30", "/Mika 设置7：30的闹钟");
        expect("在系统时钟中设置一个本地时间 00:00 的一次性闹钟。", "/Mika 00:00闹钟");
        expect("在系统时钟中设置一个本地时间 23:59 的一次性闹钟。", "/Mika 闹钟23:59");
        expect(null, null, "", "/Mika", "查看闹钟", "/Mika任务", "/Mika 任务", "/Mika 倒计时0秒",
                "/Mika 86401秒倒计时", "/Mika 99999小时倒计时", "/Mika 1.5小时倒计时", "/Mika -1秒倒计时",
                "/Mika 8:60闹钟", "/Mika 24:00闹钟", "/Mika 明天7:30的闹钟", "/Mika 工作日闹钟07:30",
                "/Mika 查看闹钟\n再执行其他操作", "/Mika 07:30闹钟，另加提醒", "/Mika 倒计时 5 分钟并打开网页",
                "/Mika 查看闹钟。 新目标", "/Mika 打开其他应用", "/Mika 1亿小时倒计时");
        System.out.println("MikaClockRequestTest: " + checks + " checks passed");
    }

    private static void expect(String expected, String... commands) {
        for (String command : commands) {
            String actual = MikaClockRequest.goal(command);
            if (!Objects.equals(expected, actual)) throw new AssertionError(command + " -> " + actual);
            checks++;
        }
    }
}
