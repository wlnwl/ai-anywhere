package local.ai.anywhere;

/** Compatibility wording for a legacy clock-goal preview. */
final class MikaClockRequest {
    static final String SHOW = "打开系统时钟并查看闹钟列表。";

    static String goal(String command) {
        if (!MikaTaskApi.isUserCommand(command) || command.length() > 100) return null;
        PhoneClockSpec spec = PhoneClockSpec.parse(command.trim().substring(5));
        if (spec == null) return null;
        switch (spec.action) {
            case SHOW: return SHOW;
            case TIMER: return "在系统时钟中设置 " + spec.amount + " 秒倒计时。";
            default: return "在系统时钟中设置一个本地时间 " + spec.time() + " 的一次性闹钟。";
        }
    }
}
