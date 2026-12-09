package local.ai.anywhere;

import java.util.Locale;

/** Explicit current-user task-history questions; not a general Mika or operation matcher. */
final class MikaTaskQuery {
    enum Kind { NONE, RECENT, LATEST }

    static Kind match(String text) {
        if (text == null || text.length() > 180) return Kind.NONE;
        String value = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", "").replaceAll("[。？！?!]+$", "");
        if (value.startsWith("/") || value.matches(".*(?:不要|别查|取消|删除|停止|重试|创建|截图|上传|发送|别人|他人|朋友|电脑|服务器|文章|示例|解释).*")) return Kind.NONE;
        value = value.replaceFirst("^(?:请|麻烦)?(?:帮我|给我|替我)?(?:看看|看一下|看下|查看|查一下|查询|列出|告诉我)?", "");
        value = value.replaceFirst("^(?:这台手机上?的?|本机的?)", "");
        value = value.replaceFirst("^(?:我的?)?(刚才的?|最近那个|最近的一个|最新的?|最后一个|上次的?)mika", "mika$1");
        if (!value.startsWith("mika")) return Kind.NONE;
        value = value.substring(4).replaceFirst("^(?:dev)?的?", "");
        if (value.matches("(?:最新|最后一个|最后一次|最近的?一个|最近一次|最近那个|上一个|上次|上个|刚才(?:那个)?)(?:的)?任务(?:的)?(?:答复|回答|结果|状态|进度|详情|失败原因)?(?:是什么|怎么样了?|完成了吗|执行完了吗|成功了吗|为什么失败了?|为什么失败|如何)?")) return Kind.LATEST;
        if (value.matches("任务(?:的)?(?:答复|回答|结果|失败原因)(?:是什么)?|任务(?:完成了吗|执行完了吗|为什么失败了?)")) return Kind.LATEST;
        if (value.matches("(?:最近|近期)?(?:有)?哪些任务(?:记录|结果)?")) return Kind.RECENT;
        if (value.matches("(?:最近|近期)?的?(?:公开)?任务(?:记录|列表|历史|状态)?(?:有哪些|怎么样|完成了吗|情况)?")) return Kind.RECENT;
        return Kind.NONE;
    }
}
