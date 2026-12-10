package local.ai.anywhere;

import org.json.JSONObject;
import java.util.List;

/** JVM checks of the Android quota presentation, using public quota-only fixtures. */
public final class AccountQuotaTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        JSONObject data = new JSONObject("{\"rateLimits\":{\"limitId\":\"codex\",\"primary\":{\"usedPercent\":99}},\"rateLimitsByLimitId\":{\"codex\":{\"limitId\":\"codex\",\"primary\":{\"usedPercent\":30,\"windowDurationMins\":10080}}}}");
        List<AccountUi.QuotaRow> details = AccountUi.quotaDetails(data);
        check(details.size() == 1 && details.get(0).label.contains("7 天 · 剩余 70%"), "Native by-limit map takes priority over legacy duplicate");
        check(!details.get(0).label.contains("重置"), "Missing reset remains absent");
        details = AccountUi.quotaDetails(new JSONObject("{\"rateLimits\":{\"primary\":{\"usedPercent\":0,\"windowDurationMins\":300}}}"));
        check(details.get(0).label.contains("5 小时 · 剩余 100%"), "Legacy native result still supported");
        details = AccountUi.quotaDetails(new JSONObject("{\"rateLimitsByLimitId\":{\"gemini-weekly\":{\"limitId\":\"gemini-weekly\",\"limitName\":\"Gemini Models\",\"primary\":{\"usedPercent\":50.2,\"windowDurationMins\":10080,\"resetsAt\":1797143896}},\"missing\":{\"limitName\":\"Claude and GPT models\",\"primary\":null,\"unavailableReason\":\"missing_window\"}}}"));
        check(details.size() == 2 && details.get(0).label.contains("Gemini Models") && details.get(0).label.contains("49.8%"), "Actual agy fraction conversion rendered");
        check(Math.abs(details.get(0).remaining - 49.8) < .0001 && details.get(1).remaining < 0, "Ring matches the percent and missing data has no ring");
        check(details.get(0).label.contains("重置"), "Valid reset displayed in device timezone");
        check(details.get(1).label.contains("没有数据不代表额度为零") && !details.get(1).label.contains("100%"), "Missing agy quota explicitly unavailable");
        check(AccountUi.quotaDetails(new JSONObject("{\"rateLimits\":{\"primary\":{\"usedPercent\":\"0\"}}}")).isEmpty(), "Wrong numeric type does not become full remaining quota");
        check(AccountUi.quotaUnavailable("account_rate_limits_authentication_required").contains("登录"), "Login reason");
        check(AccountUi.quotaUnavailable("account_rate_limits_unsupported").contains("尚不支持"), "Protocol reason");
        check(AccountUi.quotaUnavailable("cli_unavailable").contains("未找到 agy"), "Missing CLI reason");
        check(AccountUi.quotaUnavailable("timed_out").contains("超时"), "Timeout reason");
        check(AccountUi.quotaUnavailable("invalid_response").contains("格式无法识别"), "Malformed response reason");
        check(!AccountUi.quotaUnavailable("private@example.invalid token").contains("private"), "Raw backend details never displayed");
        System.out.println("AccountQuotaTest passed (" + checks + " checks)");
    }
    private static void check(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
}
