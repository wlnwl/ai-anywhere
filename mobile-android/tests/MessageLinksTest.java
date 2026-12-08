package local.ai.anywhere;

/** Standalone JVM coverage for link rendering and destination validation. */
public final class MessageLinksTest {
    public static void main(String[] args) {
        String apk = "https://downloads.example:8443/AIAnywhere.apk?release=0.7.0";
        MessageLinks.Rendered links = MessageLinks.render("[下载 APK](" + apk + ") 或复制 " + apk + "。");
        same("下载 APK 或复制 " + apk + "。", links.text);
        same(2, links.links.size());
        span(links, 0, "下载 APK", apk);
        span(links, 1, apk, apk);

        MessageLinks.Rendered delimited = MessageLinks.render(
                "读取 (https://docs.example/Page_(v2)), 然后 [页面](<HTTPS://docs.example/目录>)");
        same(2, delimited.links.size());
        span(delimited, 0, "https://docs.example/Page_(v2)", "https://docs.example/Page_(v2)");
        span(delimited, 1, "页面", "https://docs.example/%E7%9B%AE%E5%BD%95");

        String inert = "[文件](file:///tmp/file) [应用](intent://example) [相对](../test) "
                + "[命令](javascript:alert('https://evil.example')) "
                + "[本机](</D:/a.apk>) ![图片](https://images.example/file) "
                + "[凭据](https://user@docs.example/) \\[转义](https://docs.example/) "
                + "`curl https://docs.example/`\n```\nhttps://docs.example/\n```";
        MessageLinks.Rendered untouched = MessageLinks.render(inert);
        same(inert, untouched.text);
        same(0, untouched.links.size());
        same(0, MessageLinks.render("https:///missing-host http://localhost:65536/path").links.size());

        MessageLinks.Rendered ipv6 = MessageLinks.render("<http://[::1]:8080/index>");
        same(1, ipv6.links.size());
        span(ipv6, 0, "http://[::1]:8080/index", "http://[::1]:8080/index");

        String markdown = "## **下载** [APK](" + apk + ")\n- _重点_ 与 ***两种样式***，`path_to_apk`"
                + "\n```sh\ncurl https://docs.example/\n```\n保留 snake_case";
        MessageLinks.Rendered reply = MessageLinks.renderReply(markdown);
        same("下载 APK\n- 重点 与 两种样式，path_to_apk\ncurl https://docs.example/\n保留 snake_case", reply.text);
        same(1, reply.links.size());
        span(reply, 0, "APK", apk);
        same(6, reply.styles.size());
        style(reply, 0, MessageLinks.Format.HEADING, "下载 APK");
        style(reply, 1, MessageLinks.Format.STRONG, "下载");
        style(reply, 2, MessageLinks.Format.EMPHASIS, "重点");
        style(reply, 3, MessageLinks.Format.STRONG_EMPHASIS, "两种样式");
        style(reply, 4, MessageLinks.Format.CODE, "path_to_apk");
        style(reply, 5, MessageLinks.Format.CODE, "curl https://docs.example/");

        MessageLinks.Rendered emphasizedLink = MessageLinks.renderReply("**[下载](" + apk + ")**");
        same("下载", emphasizedLink.text);
        span(emphasizedLink, 0, "下载", apk);
        style(emphasizedLink, 0, MessageLinks.Format.STRONG, "下载");

        String plain = "***重点***、`x_y` 和 \\\\*转义符";
        same(plain, MessageLinks.render(plain).text);
        same(0, MessageLinks.render(plain).styles.size());
        String unpublished = "```\nhttps://docs.example/";
        same(unpublished, MessageLinks.renderReply(unpublished).text);
        same(0, MessageLinks.renderReply(unpublished).links.size());
        System.out.println("MessageLinksTest passed");
    }

    private static void span(MessageLinks.Rendered view, int index, String label, String url) {
        MessageLinks.Link link = view.links.get(index);
        same(label, view.text.substring(link.start, link.end));
        same(url, link.url);
    }

    private static void style(MessageLinks.Rendered view, int index, MessageLinks.Format format, String text) {
        MessageLinks.StyledRange range = view.styles.get(index);
        same(format, range.format);
        same(text, view.text.substring(range.start, range.end));
    }

    private static void same(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
