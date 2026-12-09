package local.ai.anywhere;

import android.content.Context;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.List;

/** Resolve a human-named launcher app in the active Android profile. No fuzzy matching. */
final class CurrentChatAppResolver {
    static final String WECHAT = "com.tencent.mm";
    static final String QQ = "com.tencent.mobileqq";

    static String resolve(Context context, String requested) {
        String target = lookupName(requested);
        LocalAgentApps apps = new LocalAgentApps(context);
        // Branded aliases and already resolved packages need only a package-scoped launcher check.
        String selected;
        if (isPackageName(target)) {
            apps.launch(target);
            selected = target;
        } else {
            selected = select(target, apps.currentEntries(target));
        }
        if (context.getPackageName().equals(selected) || "android".equals(selected)
                || "com.android.settings".equals(selected) || "com.android.systemui".equals(selected)
                || "com.android.permissioncontroller".equals(selected)
                || "com.google.android.permissioncontroller".equals(selected))
            throw new IllegalArgumentException("该应用是系统设置或操作界面，不能作为消息接收应用。");
        InputMethodManager keyboards = context.getSystemService(InputMethodManager.class);
        if (keyboards != null) {
            for (InputMethodInfo ime : keyboards.getEnabledInputMethodList()) {
                if (selected.equals(ime.getPackageName()))
                    throw new IllegalArgumentException("输入法不能作为消息接收应用。");
            }
        }
        return selected;
    }

    static String lookupName(String requested) {
        if (requested == null || requested.trim().isEmpty() || requested.length() > LocalAgentApps.MAX_QUERY_CHARS)
            throw new IllegalArgumentException("请写明当前手机上通信应用的名称或包名。");
        String name = requested.trim();
        if ("微信".equals(name) || "WeChat".equalsIgnoreCase(name)) return WECHAT;
        if ("QQ".equalsIgnoreCase(name)) return QQ;
        return name;
    }

    static String select(String name, List<LocalAgentApps.Target> entries) {
        String found = null;
        boolean packageName = isPackageName(name);
        for (LocalAgentApps.Target entry : entries) {
            if (packageName ? !name.equals(entry.packageName) : !name.equalsIgnoreCase(entry.label)) continue;
            if (found != null && !found.equals(entry.packageName))
                throw new IllegalArgumentException("当前资料有多个应用使用这个名称。请在指令中写明应用的完整包名。");
            found = entry.packageName;
        }
        if (found == null) throw new IllegalArgumentException("当前资料找不到可打开的同名应用。请核对应用名称或完整包名。");
        return found;
    }

    private static boolean isPackageName(String value) {
        return value.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+");
    }
}
