package local.ai.anywhere;

/** Small offline route for an explicit recheck or a short, single-purpose phone complaint. */
final class PhonePerformanceQuery {
    static String explicit(String text) {
        if (text == null) return null;
        String value = text.trim().replace('\u3000', ' ');
        if (!value.matches("/手机[ \\t]+[^\\r\\n]+")) return null;
        String topic = value.substring(3).trim();
        switch (topic) {
            case "性能复查": case "状态复查": return "overview";
            case "内存复查": return "memory";
            case "发热复查": case "温度复查": return "thermal";
            case "耗电复查": case "电池复查": return "power";
            default: return null;
        }
    }

    static String natural(String text) {
        if (text == null || text.length() > 100 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) return null;
        String value = text.trim().replaceAll("[ \\t\\u3000]+", "").replaceAll("[？?！!。]+$", "");
        String recheck = recheck(value);
        if (recheck != null) return recheck;
        String phone = "(?:请|麻烦)?(?:帮我看看|帮我看一下)?(?:我的手机|这台手机|这部手机|手机|本机|这台设备)";
        String before = "(?:最近|这几天|今天|现在|突然|一直|总是|经常|越来越|有点|特别|非常|太|很|好)*";
        String after = "(?:了)?(?:[，,]?(?:请帮我|帮我)?(?:看看|看一下|排查一下|查一下|找原因|查原因|怎么回事|怎么办|是什么原因))?";
        if (value.matches(phone + before + "(?:耗电(?:太快|很快|快|严重)|掉电(?:太快|很快|快|严重)|电量掉得(?:太快|很快|快)|电池不耐用)" + after)) return "power";
        if (value.matches(phone + before + "(?:发热|发烫|烫手)(?:严重|厉害|得厉害)?" + after)) return "thermal";
        if (value.matches(phone + before + "(?:内存(?:不够|不足|不够用)|内存占用(?:很高|太高|高))" + after)) return "memory";
        if (value.matches(phone + before + "(?:卡|卡顿|卡得厉害|运行慢|反应慢|变慢)" + after)) return "overview";
        return null;
    }

    private static String recheck(String value) {
        String phone = "(?:我的手机|这台手机|这部手机|手机|本机|这台设备)的?";
        String twice = "(?:两次|双次|2次)", read = "(?:读取|查看|测量|采样|检查|检测)";
        String[] topics = {"(?:性能|状态|性能状态|性能读数)", "(?:内存|内存状态|内存读数)",
                "(?:温度|发热|温度状态|温度读数)", "(?:耗电|电池|电池状态|电池读数)"};
        String[] focuses = {"overview", "memory", "thermal", "power"};
        for (int i = 0; i < topics.length; i++) {
            String topic = topics[i];
            String request = "(?:" + read + phone + twice + topic + "|" + read + twice + phone + topic
                    + "|(?:比较|对比)" + twice + phone + topic + "|(?:比较|对比)" + phone + twice + topic
                    + "|(?:再测一次|再测一遍|重新测量|重新检查|复查)" + phone + topic + "|" + phone + topic + "复查)";
            if (value.matches("(?:请|麻烦)?(?:帮我)?" + request + "(?:[，,]完成后再回答)?")) return focuses[i];
        }
        return null;
    }

    /** A multi-step or non-allowlisted recheck must not degrade to the older single-snapshot shortcut. */
    static boolean avoidsSingleSample(String text) {
        if (text == null || text.length() > 160) return false;
        String value = text.replaceAll("[ \\t\\u3000]+", "");
        boolean repeat = value.contains("两次") || value.contains("双次") || value.contains("2次") || value.contains("复查")
                || value.contains("再测") || value.contains("重新测") || value.contains("重新检查");
        boolean phone = value.contains("手机") || value.contains("本机") || value.contains("这台设备");
        boolean reading = value.contains("性能") || value.contains("状态") || value.contains("内存") || value.contains("温度")
                || value.contains("发热") || value.contains("耗电") || value.contains("电池");
        return repeat && phone && reading;
    }

    static String localFocus(String text, boolean hasModel) {
        return localFocus(text, hasModel, false, null);
    }
    static String localFocus(String text, boolean hasModel, boolean hasAttachment, String queuedProvider) {
        if (hasAttachment || (queuedProvider != null && !queuedProvider.equals("LOCAL"))) return null;
        String explicit = explicit(text);
        return explicit != null ? explicit : hasModel && !"LOCAL".equals(queuedProvider) ? null : natural(text);
    }
}
