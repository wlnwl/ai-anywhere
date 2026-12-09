package local.ai.anywhere;

import android.content.Intent;
import android.net.Uri;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A human-only ACTION_VIEW handoff. Android does not report whether a search really completed. */
final class PhoneWebSearchUi {
    private static final int OPEN_SEARCH = 0x2764;
    private final MainActivity activity;
    private Pending pending;

    PhoneWebSearchUi(MainActivity activity) { this.activity = activity; }

    boolean fromComposer(String text, Object owner, BooleanSupplier current, Consumer<String> receipt) {
        final PhoneWebSearch request;
        try { request = PhoneWebSearch.parse(text); }
        catch (IllegalArgumentException invalid) { activity.notice(invalid.getMessage()); return true; }
        if (request == null) return false;
        if (!activity.foreground || activity.isFinishing() || activity.isDestroyed() || !current.getAsBoolean()) return true;
        if (pending != null) { activity.notice("上一项网页搜索尚未返回，没有重复打开。原草稿保留。"); return true; }
        Pending operation = new Pending(owner, current, receipt); pending = operation;
        try {
            activity.startActivityForResult(new Intent(Intent.ACTION_VIEW, Uri.parse(request.url)).addCategory(Intent.CATEGORY_BROWSABLE), OPEN_SEARCH);
            if (pending == operation && current.getAsBoolean()) receipt.accept("已将网页搜索链接交给系统。\n搜索词：" + request.query
                    + "\n系统会使用默认浏览器，或让你选择应用；尚未确认网页是否打开或搜索是否完成。原草稿保留，没有向聊天模型发送搜索词。");
        } catch (android.content.ActivityNotFoundException unavailable) {
            pending = null;
            if (current.getAsBoolean()) receipt.accept("没有找到能打开 HTTPS 网页的应用，未完成搜索。请安装或启用浏览器后自行重试；原草稿保留。");
        } catch (SecurityException denied) {
            pending = null;
            if (current.getAsBoolean()) receipt.accept("系统拒绝了网页打开请求，未完成搜索。原草稿保留，没有改用其他执行方式。");
        }
        return true;
    }
    void pause() { if (pending != null) pending.left = true; }
    void resume() {
        Pending operation = pending;
        if (operation == null) return;
        if (!operation.current.getAsBoolean()) { pending = null; return; }
        if (!activity.foreground || !operation.left) return;
        pending = null;
        operation.receipt.accept("已返回 AI Anywhere。Android 未提供网页搜索的完成结果；如果刚才取消了应用选择，则没有选择浏览器。没有自动重新打开或重复搜索，原草稿仍保留。");
    }
    boolean onActivityResult(int request) {
        if (request != OPEN_SEARCH) return false;
        // RESULT_CANCELED is also normal after a browser returns; it is not evidence of cancellation.
        resume(); return true;
    }
    void cancelOwner(Object owner) { if (pending != null && pending.owner == owner) pending = null; }
    void close() { pending = null; }
    private static final class Pending {
        final Object owner;
        final BooleanSupplier current;
        final Consumer<String> receipt;
        boolean left;
        Pending(Object owner, BooleanSupplier current, Consumer<String> receipt) { this.owner = owner; this.current = current; this.receipt = receipt; }
    }
}
