package local.ai.anywhere;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.provider.OpenableColumns;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One user-selected SAF document; no file content, persistent grant or model-provided URI. */
final class LocalAgentFileShare {
    static final int MAX_QUERY_CHARS = 120, PAGE_SIZE = 20;
    enum Mode { SHARE, OPEN }
    final String name, mimeType;
    final Long size;
    private final Backend backend;
    private final Map<Mode, List<Target>> snapshots = new EnumMap<>(Mode.class);
    private volatile boolean closed;
    private boolean attempted;

    static Intent pickerIntent() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** Only call from the result of this request's actual system picker, on a worker thread. */
    static LocalAgentFileShare selected(Context context, Intent result) throws IOException {
        if (context == null || result == null) throw new IOException("没有选中文件。");
        interrupted();
        Uri uri = result.getData(); ClipData clip = result.getClipData();
        if (clip != null) {
            if (clip.getItemCount() != 1 || clip.getItemAt(0).getUri() == null
                    || clip.getItemAt(0).getIntent() != null) throw new IOException("请只选择一个文件。");
            Uri item = clip.getItemAt(0).getUri();
            if (uri != null && !uri.equals(item)) throw new IOException("系统返回了不同的文件，请重新选择一个文件。");
            uri = item;
        }
        checkSelection(uri == null ? null : uri.getScheme(), uri == null ? null : uri.getAuthority(),
                clip == null ? 0 : clip.getItemCount(), true, (result.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        AndroidBackend backend = new AndroidBackend(context, uri);
        try {
            backend.validateAccess();
            String type = checkedMime(context.getContentResolver().getType(uri));
            String name = "所选文件"; Long size = null;
            try (Cursor cursor = context.getContentResolver().query(uri,
                    new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int title = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME), bytes = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (title >= 0 && !cursor.isNull(title)) name = cursor.getString(title);
                    if (bytes >= 0 && !cursor.isNull(bytes)) { long value = cursor.getLong(bytes); if (value >= 0) size = value; }
                }
            }
            interrupted();
            return new LocalAgentFileShare(backend, name, type, size);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            throw new IOException("无法取得所选文件的有效 MIME 类型或读取授权，请重新选择。");
        }
    }

    LocalAgentFileShare(Backend backend, String name, String mimeType, Long size) {
        this.backend = backend; this.name = label(name, "所选文件"); this.mimeType = checkedMime(mimeType);
        this.size = size != null && size >= 0 ? size : null;
    }

    /** Closing the local scope never revokes somebody else's existing grant or a completed handoff. */
    void close() { closed = true; }

    synchronized String search(String query, Mode mode, int page) throws JSONException {
        live(); requireMode(mode);
        if (query == null || query.length() > MAX_QUERY_CHARS || controls(query)) throw new IllegalArgumentException("应用搜索词须不超过 120 个可显示字符。");
        if (page < 1) throw new IllegalArgumentException("页码从 1 开始。");
        List<Target> candidates = snapshots.get(mode);
        if (candidates == null) {
            backend.validate(mimeType); candidates = vetted(backend.targets(mode, mimeType, null), null);
            live(); snapshots.put(mode, candidates);
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        Map<String, Target> apps = new LinkedHashMap<>();
        for (Target target : candidates) if (target.label.toLowerCase(Locale.ROOT).contains(needle)
                || target.packageName.toLowerCase(Locale.ROOT).contains(needle)) apps.putIfAbsent(target.packageName, target);
        List<Target> matches = new ArrayList<>(apps.values());
        long offset = (page - 1L) * PAGE_SIZE;
        if (offset >= matches.size() && page != 1) throw new IllegalArgumentException("此页不在当前文件及模式的结果中。");
        JSONArray rows = new JSONArray();
        for (int i = (int) offset; i < matches.size() && rows.length() < PAGE_SIZE; i++) {
            Target target = matches.get(i); rows.put(new JSONObject().put("label", label(target.label, target.packageName)).put("package", target.packageName));
        }
        live();
        return new JSONObject().put("apps", rows).put("page", page).put("total", matches.size())
                .put("next_page", offset + rows.length() < matches.size() ? page + 1 : JSONObject.NULL)
                .put("mode", mode == Mode.SHARE ? "share" : "open").put("mime", mimeType)
                .put("scope", "当前资料中实际支持所选文件类型和此操作的可见应用；不要求桌面入口。").toString();
    }

    Prepared prepare(String packageName, Mode mode) {
        live(); requireMode(mode); String exact = exactPackage(packageName);
        backend.validate(mimeType);
        List<Target> targets = vetted(backend.targets(mode, mimeType, exact), exact);
        live(); if (targets.isEmpty()) throw noTarget();
        return new Prepared(this, exact, mode, targets);
    }

    private Prepared select(Prepared prepared, String component) {
        live(); boolean offered = false;
        for (Entry entry : prepared.entries) offered |= entry.component.equals(component);
        if (!offered) throw new IllegalArgumentException("请使用本次展示的当前资料入口。");
        backend.validate(mimeType);
        List<Target> targets = vetted(backend.targets(prepared.mode, mimeType, prepared.packageName), prepared.packageName);
        targets.removeIf(target -> !target.component().equals(component));
        live(); if (targets.isEmpty()) throw noTarget();
        return new Prepared(this, prepared.packageName, prepared.mode, targets);
    }

    private void open(Activity activity, Prepared prepared) {
        live();
        if (prepared.requiresSelection()) throw new IllegalArgumentException("请先在本应用内选择一个具体入口，尚未交接文件。");
        backend.validate(mimeType);
        String component = prepared.entries.get(0).component; boolean stillAvailable = false;
        for (Target target : vetted(backend.targets(prepared.mode, mimeType, prepared.packageName), prepared.packageName))
            stillAvailable |= target.component().equals(component);
        if (!stillAvailable) throw noTarget();
        synchronized (this) {
            live(); if (attempted) throw new IllegalStateException("本次文件已经尝试交接，请重新选取后再操作。");
            attempted = true;
        }
        backend.open(activity, prepared.mode, mimeType, prepared.packageName, component);
    }

    static final class Prepared {
        final String detail, acceptedMessage;
        final List<Entry> entries;
        private final LocalAgentFileShare owner;
        private final String packageName;
        private final Mode mode;
        Prepared(LocalAgentFileShare owner, String packageName, Mode mode, List<Target> targets) {
            this.owner = owner; this.packageName = packageName; this.mode = mode;
            List<Entry> choices = new ArrayList<>();
            for (Target target : targets) choices.add(new Entry(target.label.equals(target.entryLabel)
                    ? target.label : target.label + " · " + target.entryLabel, target.component()));
            entries = Collections.unmodifiableList(choices);
            detail = (mode == Mode.SHARE ? "分享所选文件" : "打开所选文件") + "\n目标：" + entries.get(0).label + "（" + packageName
                    + "）\n所属资料：当前资料\n文件：" + owner.name + "\n实际 MIME：" + owner.mimeType
                    + "\n大小：" + (owner.size == null ? "文件提供方未报告" : owner.size + " 字节")
                    + "\n仅授予目标应用临时读取所选文件的权限。";
            acceptedMessage = mode == Mode.SHARE
                    ? "系统已接受将所选文件交给当前资料指定应用的分享请求；未确认发送或发布。"
                    : "系统已接受在当前资料指定应用中打开所选文件的请求；未确认文件已显示或后续操作。";
        }
        boolean requiresSelection() { return entries.size() > 1; }
        Prepared select(String component) { return owner.select(this, component); }
        void open(Activity activity) { owner.open(activity, this); }
    }

    static final class Entry {
        final String label, component;
        Entry(String label, String component) { this.label = label; this.component = component; }
    }
    static final class Target {
        final String label, entryLabel, packageName, activity;
        final boolean usable;
        Target(String label, String packageName, String activity, boolean usable) {
            this(label, label, packageName, activity, usable);
        }
        Target(String appLabel, String entryLabel, String packageName, String activity, boolean usable) {
            this.label = label(appLabel, packageName); this.entryLabel = label(entryLabel, this.label);
            this.packageName = packageName; this.activity = activity; this.usable = usable;
        }
        String component() { return packageName + "/" + activity; }
    }
    interface Backend {
        String ownPackage();
        void validate(String expectedMime);
        List<Target> targets(Mode mode, String mime, String exactPackage);
        void open(Activity activity, Mode mode, String mime, String exactPackage, String component);
    }

    private void live() {
        if (closed || Thread.currentThread().isInterrupted()) throw new IllegalStateException("本次文件交接已结束或取消，请重新选择文件。");
    }
    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("文件选择已取消。");
    }
    static void checkSelection(String scheme, String authority, int clipCount, boolean sameUri, boolean readGrant) throws IOException {
        if (clipCount < 0 || clipCount > 1 || !sameUri) throw new IOException("请只选择一个文件。");
        if (!"content".equals(scheme) || authority == null || authority.isEmpty())
            throw new IOException("请通过系统文件选择器选择一个可读取的文件。");
        if (!readGrant) throw new IOException("系统没有提供所选文件的临时读取授权，请重新选择。");
    }
    private static void requireMode(Mode mode) { if (mode == null) throw new IllegalArgumentException("请选择分享或打开文件。"); }
    private static IllegalArgumentException noTarget() { return new IllegalArgumentException("当前资料的指定应用没有可用的此文件类型入口，或入口已变化；没有交给其他应用或资料。"); }
    static String checkedMime(String value) {
        if (value == null || value.length() > 255 || !value.matches("[!#$%&'+.^_`|~0-9A-Za-z-]+/[!#$%&'+.^_`|~0-9A-Za-z-]+")
                || value.equalsIgnoreCase("vnd.android.document/directory"))
            throw new IllegalArgumentException("文件提供方没有返回可用的文件 MIME 类型；没有按扩展名猜测。");
        return value.toLowerCase(Locale.ROOT);
    }
    private static String exactPackage(String value) {
        if (value == null || value.length() > 255 || !value.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*"))
            throw new IllegalArgumentException("请使用选中应用的完整包名，不支持组件、路径或通配符。");
        return value;
    }
    private static boolean controls(String value) { return value.matches("(?s).*[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}].*"); }
    private static String label(String value, String fallback) {
        String safe = value == null || value.isEmpty() ? fallback : value;
        if (safe == null) safe = "未知应用";
        safe = safe.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
        return safe.length() > 200 ? safe.substring(0, 200) + "…" : safe;
    }
    private List<Target> vetted(List<Target> source, String exact) {
        List<Target> result = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Target target : source) {
            if (target != null && target.usable && target.packageName != null && target.activity != null && !target.activity.isEmpty()
                    && !target.packageName.equals(backend.ownPackage())
                    && (exact == null || exact.equals(target.packageName)) && seen.add(target.component())) result.add(target);
        }
        result.sort(Comparator.comparing((Target target) -> target.label.toLowerCase(Locale.ROOT))
                .thenComparing(target -> target.label).thenComparing(target -> target.packageName).thenComparing(target -> target.activity));
        return result;
    }

    private static final class AndroidBackend implements Backend {
        private final Context context;
        private final Uri uri;
        AndroidBackend(Context context, Uri uri) { this.context = context; this.uri = uri; }
        public String ownPackage() { return context.getPackageName(); }
        void validateAccess() {
            LocalAgentApps.requireAvailableProfile(context, "current");
            if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)
                throw new SecurityException("所选文件的读取授权已失效，请重新选择。");
        }
        public void validate(String expectedMime) {
            validateAccess();
            if (!expectedMime.equals(checkedMime(context.getContentResolver().getType(uri))))
                throw new IllegalStateException("文件类型已变化，请重新选择并确认。");
        }
        public List<Target> targets(Mode mode, String mime, String exactPackage) {
            Intent intent = request(mode, mime);
            if (exactPackage != null) intent.setPackage(exactPackage);
            List<Target> result = new ArrayList<>();
            Map<String, String> labels = new LinkedHashMap<>(); PackageManager packages = context.getPackageManager();
            for (LocalAgentApps.Target target : LocalAgentApps.currentFileTargets(context, intent)) {
                if (target.packageName.equals(ownPackage())) continue; // This app's SEND handler only accepts EXTRA_TEXT.
                String appLabel = labels.get(target.packageName);
                if (appLabel == null) {
                    try { appLabel = String.valueOf(packages.getApplicationLabel(packages.getApplicationInfo(target.packageName, 0))); }
                    catch (PackageManager.NameNotFoundException removed) { continue; }
                    labels.put(target.packageName, appLabel);
                }
                result.add(new Target(appLabel, target.label, target.packageName, target.activity, true));
            }
            return result;
        }
        private Intent request(Mode mode, String mime) {
            return mode == Mode.SHARE ? new Intent(Intent.ACTION_SEND).setType(mime)
                    : new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime);
        }
        public void open(Activity activity, Mode mode, String mime, String exactPackage, String component) {
            Intent intent = request(mode, mime).setPackage(exactPackage).setComponent(ComponentName.unflattenFromString(component));
            if (mode == Mode.SHARE) intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.setClipData(new ClipData("所选文件", new String[] {mime}, new ClipData.Item(uri)));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        }
    }
}
