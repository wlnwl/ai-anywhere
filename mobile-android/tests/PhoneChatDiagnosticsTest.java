package local.ai.anywhere;

/** Pure Java entry point: exercises matching and presentation without calling Android framework stubs. */
public final class PhoneChatDiagnosticsTest {
    private static int checks;

    public static void main(String[] args) {
        matching();
        networkMatching();
        readings();
        System.out.println("PhoneChatDiagnosticsTest passed (" + checks + " checks)");
    }

    private static void matching() {
        match("/手机", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match("/手机 状态", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match(" /手机 内存 ", PhoneChatDiagnostics.Kind.MEMORY);
        match("/手机 存储", PhoneChatDiagnostics.Kind.STORAGE);
        match("/手机 电池", PhoneChatDiagnostics.Kind.BATTERY);
        match("/手机 温度", PhoneChatDiagnostics.Kind.THERMAL);
        match("/手机 Mika", null);
        match("/手机 设备", PhoneChatDiagnostics.Kind.DEVICE);
        match("这台手机是什么型号", PhoneChatDiagnostics.Kind.DEVICE);
        match("这部手机安卓版本是多少？", PhoneChatDiagnostics.Kind.DEVICE);
        match("本机系统版本是什么", PhoneChatDiagnostics.Kind.DEVICE);
        match("我的手机内存还剩多少？", PhoneChatDiagnostics.Kind.MEMORY);
        match("看看手机内存", PhoneChatDiagnostics.Kind.MEMORY);
        match("帮我查一下手机可用空间", PhoneChatDiagnostics.Kind.STORAGE);
        match("手机电量多少", PhoneChatDiagnostics.Kind.BATTERY);
        match("内存还剩多少", PhoneChatDiagnostics.Kind.MEMORY);
        match("电池还剩多少", PhoneChatDiagnostics.Kind.BATTERY);
        match("查询手机温度", PhoneChatDiagnostics.Kind.THERMAL);
        match("手机电池多少度", PhoneChatDiagnostics.Kind.BATTERY);
        match("Mika 现在是什么状态？", null);
        match("Mika 还在运行吗", null);
        match("Mika 已连接吗", null);
        match("手机为什么这么卡？", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match("这部手机发烫是什么原因", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match("为什么手机发热", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match("查看本机内存和电池", PhoneChatDiagnostics.Kind.PERFORMANCE);
        match("检查手机状态", PhoneChatDiagnostics.Kind.PERFORMANCE);
        for (String text : new String[] {null, "", "你好", "Mika", "手机", "手机内存", "/手机 删除", "/手机 内存; id",
                "/手机 电池\nrm -rf /", "电脑还剩多少内存", "云服务器内存多少", "远程手机温度多少",
                "别人的手机内存还剩多少", "朋友手机为什么卡", "小明的手机内存是多少", "查看小明手机温度", "小明的 Mika 运行正常吗", "查看小明 Mika 状态",
                "帮我写一篇手机内存文章", "给我写个手机内存脚本", "介绍手机内存原理", "推荐手机内存检测工具",
                "不要查询手机电量", "不用看手机温度", "如何查看手机内存", "手机内存怎么升级", "清理手机内存",
                "如果手机发烫是什么原因", "帮我安装 Mika", "Mika 怎么开发", "查询服务器的 Mika 状态"}) match(text, null);
    }

    private static void readings() {
        long gib = 1024L * 1024 * 1024;
        PhoneChatDiagnostics.Result memory = PhoneChatDiagnostics.memoryReading(8 * gib, 2 * gib, false);
        check(memory.text.contains("可用 2.00 GiB / 总计 8.00 GiB"), "memory units and values");
        check(memory.text.contains("系统低内存状态：否"), "actual low-memory flag");
        check(!memory.partial, "complete memory reading");
        check(PhoneChatDiagnostics.memoryReading(8 * gib, 0, true).text.contains("状态：是"), "zero available is real");
        check(PhoneChatDiagnostics.memoryReading(0, 0, false).partial, "missing total memory");
        check(PhoneChatDiagnostics.memoryReading(gib, gib + 1, false).partial, "invalid available memory");
        check(PhoneChatDiagnostics.storageReading(128 * gib, 32 * gib).text.contains("已占用 96.00 GiB"), "data partition storage");
        check(PhoneChatDiagnostics.storageReading(0, 0).partial, "storage absent");
        check(PhoneChatDiagnostics.bytes(gib / 2).equals("512.0 MiB"), "binary units accurately named");
        check(PhoneChatDiagnostics.bytes(-1).equals("未获取"), "no fake negative byte reading");
        PhoneChatDiagnostics.Result battery = PhoneChatDiagnostics.batteryReading(72, 2, 10, 387, 4100, 2);
        check(battery.text.contains("电量：72%"), "BatteryManager capacity preferred");
        check(battery.text.contains("38.7 °C") && battery.text.contains("4.100 V"), "Android temperature and voltage units");
        check(battery.text.contains("正在充电") && !battery.partial, "charging status");
        PhoneChatDiagnostics.Result fallback = PhoneChatDiagnostics.batteryReading(Integer.MIN_VALUE, 3, 4, 0, 3900, 3);
        check(fallback.text.contains("75%") && fallback.text.contains("0.0 °C") && !fallback.partial, "fallback scale and real zero temperature");
        PhoneChatDiagnostics.Result absent = PhoneChatDiagnostics.batteryReading(Integer.MIN_VALUE, null, null, null, null, null);
        check(absent.partial && !absent.text.contains("0.0 °C") && !absent.text.contains("电量：0%"), "absent does not become zero");
        check(PhoneChatDiagnostics.batteryReading(-1, 5, 0, Integer.MIN_VALUE, -1, 1).partial, "invalid scale and sentinel are unavailable");
        check(PhoneChatDiagnostics.batteryReading(0, null, null, 270, 3700, 3).text.contains("电量：0%"), "zero capacity is valid");
        check(PhoneChatDiagnostics.thermalLabel(0).equals("未报告热限制"), "no thermal limitation does not mean zero degrees");
        for (int i = 0; i <= 6; i++) check(PhoneChatDiagnostics.thermalLabel(i) != null, "known thermal grade " + i);
        check(PhoneChatDiagnostics.thermalLabel(-1) == null && PhoneChatDiagnostics.thermalLabel(7) == null, "unknown thermal levels");
    }

    private static void networkMatching() {
        for (String text : new String[] {"/手机 网络", " /手机\t网络  ", "查看手机网络", "看看手机网络状态", "帮我检查本机网络",
                "我的手机网络正常吗？", "本机联网状态", "这台手机能上网吗", "手机有网络吗？", "手机断网了", "我的手机没网",
                "这部手机没有网络", "为什么我的手机上不了网", "手机为什么连不上网？", "手机怎么突然断网了",
                "WiFi连着上不了网", "Wi-Fi 连上了但是上不了网", "我的WiFi已连接却不能上网", "手机连着WiFi但上不了网",
                "这台手机WiFi连接上了还是没网", "为什么我的手机WiFi连着却上不了网？", "请帮我查一下手机网络状态"}) {
            match(text, PhoneChatDiagnostics.Kind.NETWORK);
        }
        for (String text : new String[] {"/手机 网络 深入分析", "帮我深入分析手机断网原因", "用模型检查手机网络", "手机上不了网，请分析日志",
                "解释手机网络验证原理", "写一篇手机网络文章", "介绍wifi联网", "如果手机没网怎么办", "不要查询手机网络",
                "别查手机网络", "如何查看手机网络", "帮我设置手机网络", "打开手机网络", "帮我切换wifi", "帮我排查手机网络",
                "诊断手机网络并给出详细修复方案", "检查手机网络并上传日志", "查询手机网络和电池", "查服务器网络", "电脑没网了",
                "远程手机断网了", "朋友手机断网了", "小明的手机没网", "查看小明手机网络", "他的手机WiFi连着上不了网",
                "测试模型为什么连不上网", "为什么模型无法联网", "手机网络", "网络原理是什么", "网络安全吗？", "查询网络密码",
                "手机的IP是多少", "查看WiFi密码", "手机WiFi连着上不了网\n发送私人文件", "手机断网了;id", "检查网络教程"}) match(text, null);
    }

    private static void match(String input, PhoneChatDiagnostics.Kind expected) {
        check(PhoneChatDiagnostics.match(input) == expected, "match [" + input + "] expected " + expected + " got " + PhoneChatDiagnostics.match(input));
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
