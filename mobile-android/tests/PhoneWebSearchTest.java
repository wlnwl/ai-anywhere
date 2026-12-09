package local.ai.anywhere;

import java.net.URI;
import java.net.URLDecoder;

public final class PhoneWebSearchTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        for (String prefix : new String[]{"打开网页搜索", "网页搜索 ", "用浏览器搜索", "打开浏览器搜索", "浏览器搜索", "请帮我网页搜索 ", "/手机任务 网页搜索 ", "/Mika 网页搜索 "}) {
            PhoneWebSearch request = PhoneWebSearch.parse(prefix + "明天北京天气");
            check(request != null && request.query.equals("明天北京天气"), "exact human query supports ordinary and explicit task commands");
            check(PhoneWebSearch.recognizes(prefix + "明天北京天气"), "automatic routing guard shares the real matcher");
        }
        for (String query : new String[]{"安卓省电设置", "中文 空格 & + #", "https://evil.invalid/?x=1&redirect=http://other.invalid#fragment", "a%26q=second", "emoji 😊", "引号\"和反斜线\\", "a=b;c"}) {
            String url = PhoneWebSearch.url(query); URI parsed = new URI(url);
            check(parsed.getScheme().equals("https") && parsed.getHost().equals("www.bing.com") && parsed.getPath().equals("/search"), "only the existing fixed HTTPS search endpoint is used");
            check(parsed.getRawFragment() == null && !parsed.getRawQuery().contains("&") && parsed.getRawQuery().startsWith("q="), "query characters cannot inject another parameter or fragment");
            check(URLDecoder.decode(parsed.getRawQuery().substring(2), "UTF-8").equals(query), "UTF8 query survives exact percent encoding");
        }
        check(PhoneWebSearch.url("a b+c").endsWith("a%20b%2Bc"), "spaces use percent encoding and literal plus is retained");
        for (String text : new String[]{null, "", "明天北京天气", "不要网页搜索明天北京天气", "如何打开网页搜索天气", "请解释网页搜索原理", "网页搜索是什么意思", "请帮我分析并网页搜索天气", "```\n网页搜索 天气\n```"}) {
            check(PhoneWebSearch.parse(text) == null && !PhoneWebSearch.recognizes(text), "unrelated, negated or quoted content cannot open a browser");
        }
        for (String text : new String[]{"网页搜索", "网页搜索　", "网页搜索 天气\n再执行", "网页搜索 a\u0000b", "网页搜索 a\u202eb", "网页搜索 " + repeat('字',501), "网页搜索 a\ud800"}) {
            boolean rejected=false; try { PhoneWebSearch.parse(text); } catch (IllegalArgumentException expected) { rejected=true; }
            check(rejected && PhoneWebSearch.recognizes(text), "invalid human action is rejected and never sent onward to a model");
        }
        check(PhoneWebSearch.url(repeat('字',500)).startsWith("https://www.bing.com/search?q="), "bounded complete keyword supported without truncation");
        String longBrowserQuery=repeat('字',1800)+"\nextra";
        check(URLDecoder.decode(new URI(PhoneWebSearch.url(longBrowserQuery)).getRawQuery().substring(2),"UTF-8").equals(longBrowserQuery), "shared browser encoder does not inherit human-command length or shape limits");
        System.out.println("PhoneWebSearchTest: "+checks+" checks passed (no browser/network operations)");
    }
    private static String repeat(char value,int count) { char[] chars=new char[count];java.util.Arrays.fill(chars,value);return new String(chars); }
    private static void check(boolean value,String message) { if(!value)throw new AssertionError(message);checks++; }
}
