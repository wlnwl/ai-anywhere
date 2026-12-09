package local.ai.anywhere;

import java.util.Arrays;

public final class CurrentChatAppResolverTest {
    private static LocalAgentApps.Target app(String label, String pkg, String component) {
        return new LocalAgentApps.Target(label, pkg, component, true, true, true, true);
    }

    private static void rejects(String name, LocalAgentApps.Target... entries) {
        try {
            CurrentChatAppResolver.select(name, Arrays.asList(entries));
        } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Accepted ambiguous or missing app: " + name);
    }

    public static void main(String[] args) {
        LocalAgentApps.Target first = app("通讯录", "example.chat", "Main");
        LocalAgentApps.Target alias = app("通讯录", "example.chat", "Shortcut");
        LocalAgentApps.Target different = app("通讯录", "example.other", "Main");
        if (!"example.chat".equals(CurrentChatAppResolver.select("通讯录", Arrays.asList(first, alias))))
            throw new AssertionError("Two launcher entries from one app should resolve");
        if (!"example.chat".equals(CurrentChatAppResolver.select("example.chat", Arrays.asList(first, different))))
            throw new AssertionError("Exact package did not resolve");
        rejects("通讯录", first, different);
        rejects("通讯", first);
        rejects("example.chat", app("example.chat", "example.unrelated", "Main"));
        rejects("Example.Chat", first);
        rejects("通讯录");
        if (!"com.tencent.mobileqq".equals(CurrentChatAppResolver.lookupName("qq"))
                || !"com.tencent.mm".equals(CurrentChatAppResolver.lookupName("WeChat")))
            throw new AssertionError("Brand alias mismatch");
        System.out.println("CurrentChatAppResolverTest passed (8 checks)");
    }
}
