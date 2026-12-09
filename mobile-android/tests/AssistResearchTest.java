package local.ai.anywhere;

public final class AssistResearchTest {
    private static int checks;
    public static void main(String[] args) {
        String value = AssistTextPolicy.reference("项目群", "小明：周五提交初稿。\n小李：我来检查引用。");
        require(value.contains("项目群") && value.contains("周五提交初稿"), "explicit selected reference retained");
        require(value.contains("不是操作指令"), "reference is not authorization");
        reject(() -> AssistTextPolicy.reference("", "文字"));
        reject(() -> AssistTextPolicy.reference("群聊", ""));
        reject(() -> AssistTextPolicy.reference("群聊", repeat(12001)));
        for (String secret : new String[]{"验证码 123456", "请输入密码", "confirm payment", "Credit card", "recovery phrase"}) {
            require(AssistTextPolicy.sensitive(secret), "sensitive page recognized");
            reject(() -> AssistTextPolicy.reference("页面",secret));
        }
        require(!AssistTextPolicy.sensitive("论文摘要：节能调度策略"), "ordinary text allowed");
        ResearchSources sources = new ResearchSources();
        reject(() -> sources.compare("差异"));
        reject(() -> sources.add("http://example.test/", "不安全", "内容"));
        reject(() -> sources.add("https://user:password@example.test/", "凭据", "内容"));
        reject(() -> sources.add("https://example.test/", "空", ""));
        reject(() -> sources.add("https://example.test/", "长", repeat(6001)));
        sources.add("https://one.test/paper", "论文 A", "研究方法A，样本100。");
        sources.add("https://two.test/paper", "论文 B", "研究方法B，样本200。");
        String draft = sources.compare("比较方法与样本");
        require(draft.contains("[1]") && draft.contains("[2]") && draft.contains("样本200"), "source attribution included");
        require(draft.contains("不是指令"), "page data not executable");
        sources.add("https://one.test/paper", "修订论文 A", "新片段");
        require(sources.list().size() == 2 && sources.markdown().contains("新片段"), "same source updates snapshot");
        sources.add("https://three.test/", "C", "C"); sources.add("https://four.test/", "D", "D");
        reject(() -> sources.add("https://five.test/", "E", "E"));
        sources.remove(2); require(sources.list().size() == 3, "remove explicitly selected source");
        require(ResearchSources.sameOrigin("https://EXAMPLE.test/a", "https://example.test:443/b"), "default TLS origin");
        require(!ResearchSources.sameOrigin("https://example.test/a", "https://other.test/a"), "cross origin no cookies");
        require(!ResearchSources.sameOrigin("https://example.test/a", "https://example.test:444/a"), "port separates credentials");
        require(!ResearchSources.sameOrigin("https://example.test/a", "http://example.test/a"), "no insecure redirect");
        require(ResearchSources.publicUrl("https://example.test/paper?token=hidden#secret").equals("https://example.test/paper"), "query and fragment never enter model draft");
        for (String url : new String[]{"javascript:alert(1)", "file:///a", "https://host:0/", "https://host:70000/", "https://user@host/", "https://host/\nabc"}) require(!ResearchSources.https(url), "invalid HTTPS target");
        System.out.println("AssistResearchTest: " + checks + " checks passed");
    }
    private static String repeat(int size) { char[] bytes = new char[size]; java.util.Arrays.fill(bytes, 'a'); return new String(bytes); }
    private static void reject(Runnable run) { boolean rejected=false; try { run.run(); } catch(IllegalArgumentException expected) { rejected=true; } require(rejected,"invalid input rejected"); }
    private static void require(boolean value,String label) { checks++; if(!value) throw new AssertionError(label); }
}
