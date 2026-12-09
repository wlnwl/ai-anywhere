package local.ai.anywhere;

import android.app.Activity;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import static local.ai.anywhere.LocalAgentFileShare.*;

/** Tests the actual selection/dispatch plan; Android URI grant delivery is separate device QA. */
public final class LocalAgentFileShareTest {
    private static int checks;
    interface Action { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        selection(); discovery(); dispatch(); changed(); cancellation(); bounds();
        System.out.println("LocalAgentFileShareTest: " + checks + " checks passed (single selection, real MIME routing, isolated modes, explicit choice, cancellation; Android grant receipt requires device QA)");
    }

    private static void selection() throws Exception {
        checkSelection("content", "provider.example", 0, true, true); checks++;
        checkSelection("content", "provider.example", 1, true, true); checks++;
        for (String scheme : new String[] {null, "", "file", "https", "http", "intent", "CONTENT"})
            rejectIo(() -> checkSelection(scheme, "provider", 0, true, true), "only system content URI accepted");
        rejectIo(() -> checkSelection("content", null, 0, true, true), "missing authority");
        rejectIo(() -> checkSelection("content", "", 0, true, true), "empty authority");
        rejectIo(() -> checkSelection("content", "provider", 2, true, true), "multiple documents rejected");
        rejectIo(() -> checkSelection("content", "provider", 1, false, true), "different data and clip documents rejected");
        rejectIo(() -> checkSelection("content", "provider", 1, true, false), "missing read grant rejected");
        for (String mime : new String[] {null, "", "*/*", "image/*", "text/plain; charset=utf-8", " text/plain", "text/plain\n", "file", "vnd.android.document/directory"})
            reject(() -> checkedMime(mime), "unusable or inferred MIME rejected");
        for (String mime : new String[] {"application/pdf", "text/plain", "image/jpeg", "application/octet-stream", "application/vnd.example+json"})
            check(checkedMime(mime).equals(mime), "actual specific MIME accepted " + mime);
        check(checkedMime("APPLICATION/PDF").equals("application/pdf"), "MIME case normalized");
        LocalAgentFileShare document = new LocalAgentFileShare(new Fake(), "report\n\u202E.pdf", "application/pdf", -1L);
        check(document.name.equals("report  .pdf") && document.size == null, "provider name controls removed, unknown size not zero");
        check(new LocalAgentFileShare(new Fake(), null, "text/plain", 0L).size == 0, "actual empty file size preserved");
    }

    private static void discovery() throws Exception {
        Fake backend = new Fake();
        backend.add(Mode.SHARE, "application/pdf", "Reader", "example.reader", "Receive");
        backend.add(Mode.SHARE, "application/pdf", "Reader second", "example.reader", "ReceiveTwo");
        backend.add(Mode.OPEN, "application/pdf", "Viewer", "example.viewer", "View");
        backend.add(Mode.SHARE, "image/png", "Pictures", "example.images", "ReceiveImage");
        backend.rows.add(new Row(Mode.SHARE, "application/pdf", new Target("Private", "example.private", "Receive", false)));
        backend.add(Mode.SHARE, "application/pdf", "AI Anywhere", "local.ai.anywhere", "MainActivity");
        LocalAgentFileShare document = new LocalAgentFileShare(backend, "private-report.pdf", "application/pdf", 123L);
        JSONObject first = new JSONObject(document.search("", Mode.SHARE, 1));
        check(first.getInt("total") == 1 && first.getJSONArray("apps").getJSONObject(0).getString("package").equals("example.reader"), "one package per MIME-compatible usable sharing app");
        reject(() -> document.prepare("local.ai.anywhere", Mode.SHARE), "own text-only SEND handler cannot silently consume an EXTRA_STREAM file");
        check(!first.toString().contains("private-report.pdf") && !first.toString().contains("content://"), "search result does not carry filename or URI");
        check(backend.queries.size() == 2 && backend.queries.get(0).equals("SHARE|application/pdf|null"), "discovery uses exact real MIME and action");
        check(new JSONObject(document.search("rEaDeR", Mode.SHARE, 1)).getInt("total") == 1 && backend.queries.size() == 2, "new search term filters cached selected-file MIME snapshot");
        check(new JSONObject(document.search("VIEWER", Mode.OPEN, 1)).getInt("total") == 1 && backend.queries.size() == 3, "VIEW has independent matching and snapshot");
        check(new JSONObject(document.search("reader", Mode.OPEN, 1)).getInt("total") == 0, "SEND targets never reused for VIEW");
        backend.rows.clear();
        check(new JSONObject(document.search("example.reader", Mode.SHARE, 1)).getInt("total") == 1, "stable candidate snapshot until actual handoff revalidation");
        reject(() -> document.prepare("example.reader", Mode.SHARE), "removed cached target cannot be prepared");
        check(backend.opens.isEmpty(), "search and prepare failure do not start any app");
    }

    private static void dispatch() throws Exception {
        Fake backend = new Fake();
        backend.add(Mode.SHARE, "application/pdf", "Receiver", "example.receiver", "Receive");
        backend.add(Mode.SHARE, "application/pdf", "Other entry", "example.receiver", "Other");
        backend.add(Mode.SHARE, "application/pdf", "Another app", "example.foreign", "Receive");
        backend.add(Mode.OPEN, "application/pdf", "Viewer", "example.receiver", "View");
        LocalAgentFileShare document = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", 2048L);
        Prepared prepared = document.prepare("example.receiver", Mode.SHARE);
        check(prepared.entries.size() == 2 && prepared.requiresSelection(), "same package multiple handlers require explicit local selection");
        check(prepared.detail.contains("当前资料") && prepared.detail.contains("file.pdf") && prepared.detail.contains("application/pdf") && prepared.detail.contains("2048 字节"), "local preview identifies actual file type, name, size and target");
        check(!prepared.acceptedMessage.contains("file.pdf") && !prepared.acceptedMessage.contains("application/pdf"), "model receipt is minimal and omits selected metadata");
        reject(() -> prepared.open(null), "no system multi-profile chooser or first-handler fallback");
        reject(() -> prepared.select("example.foreign/Receive"), "cannot switch package through component");
        reject(() -> prepared.select("example.receiver/View"), "VIEW-only entry cannot receive a share");
        backend.add(Mode.SHARE, "application/pdf", "Later entry", "example.receiver", "New");
        reject(() -> prepared.select("example.receiver/New"), "unseen newly installed handler requires a fresh preview");
        check(backend.opens.isEmpty(), "selection/cancellation does not perform handoff");
        Prepared exact = prepared.select("example.receiver/Other");
        check(exact.entries.size() == 1 && !exact.requiresSelection() && backend.opens.isEmpty(), "explicit selection only prepares one component");
        int queries = backend.queries.size(); exact.open(null);
        check(backend.queries.size() == queries + 1 && backend.opens.equals(Collections.singletonList("SHARE|application/pdf|example.receiver|example.receiver/Other")), "confirmation re-resolves exact MIME, package and selected component before one handoff");
        rejectState(() -> exact.open(null), "same selected document cannot be sent twice");
        LocalAgentFileShare viewDocument = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", null);
        Prepared viewer = viewDocument.prepare("example.receiver", Mode.OPEN); viewer.open(null);
        check(backend.opens.get(1).equals("OPEN|application/pdf|example.receiver|example.receiver/View"), "opening file uses its separately matched VIEW entry");
        check(viewer.acceptedMessage.contains("未确认文件已显示") && exact.acceptedMessage.contains("未确认发送或发布"), "receipts only claim system handoff");
        check(viewer.detail.contains("文件提供方未报告"), "unknown size is explicit in preview");
        try { prepared.entries.clear(); throw new AssertionError("mutable entries"); } catch (UnsupportedOperationException expected) { checks++; }
    }

    private static void changed() throws Exception {
        Fake backend = single(); LocalAgentFileShare document = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", 1L);
        Prepared prepared = document.prepare("example.receiver", Mode.SHARE);
        backend.rows.clear(); backend.add(Mode.OPEN, "application/pdf", "Viewer", "example.receiver", "Receive");
        Prepared changedAction = prepared;
        reject(() -> changedAction.open(null), "component no longer supports selected operation");
        check(backend.opens.isEmpty(), "mode change never falls back to other action");
        backend = single(); document = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", 1L); prepared = document.prepare("example.receiver", Mode.SHARE);
        backend.mime = "image/png";
        Prepared changedMime = prepared; rejectState(() -> changedMime.open(null), "source MIME change requires selecting and confirming again");
        check(backend.opens.isEmpty(), "changed type not handed to previously chosen app");
        backend.mime = "application/pdf"; backend.readable = false;
        rejectState(() -> changedMime.open(null), "revoked read permission prevents handoff");
        check(backend.opens.isEmpty(), "no target receives a document after access was revoked");
        Fake hostile = single(); hostile.ignoreExact = true; hostile.add(Mode.SHARE, "application/pdf", "Wrong", "example.foreign", "Receive");
        LocalAgentFileShare filtered = new LocalAgentFileShare(hostile, "file.pdf", "application/pdf", 1L);
        check(filtered.prepare("example.receiver", Mode.SHARE).entries.size() == 1, "core excludes any backend candidate with a different package");
        reject(() -> filtered.prepare("example.missing", Mode.SHARE), "missing exact package does not fall back to other handlers");
        Fake named = new Fake(); named.rows.add(new Row(Mode.OPEN, "application/pdf", new Target("PDF Reader", "Read a document", "example.reader", "View", true)));
        LocalAgentFileShare names = new LocalAgentFileShare(named, "file.pdf", "application/pdf", 1L);
        check(new JSONObject(names.search("PDF Reader", Mode.OPEN, 1)).getJSONArray("apps").getJSONObject(0).getString("label").equals("PDF Reader"), "application-name search uses actual app label");
        check(names.prepare("example.reader", Mode.OPEN).entries.get(0).label.equals("PDF Reader · Read a document"), "entry chooser distinguishes application and activity labels");
    }

    private static void cancellation() throws Exception {
        Fake backend = single(); LocalAgentFileShare document = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", 1L);
        Prepared prepared = document.prepare("example.receiver", Mode.SHARE); document.close();
        rejectState(() -> prepared.open(null), "close invalidates a prepared handoff");
        rejectState(() -> prepared.select("example.receiver/Receive"), "close invalidates old selection");
        rejectState(() -> document.search("", Mode.SHARE, 1), "close prevents new query");
        rejectState(() -> document.prepare("example.receiver", Mode.SHARE), "close prevents new preparation");
        check(backend.opens.isEmpty(), "closing never grants or starts a target");
        Fake late = single(); LocalAgentFileShare other = new LocalAgentFileShare(late, "file.pdf", "application/pdf", 1L);
        late.afterQuery = other::close;
        rejectState(() -> other.prepare("example.receiver", Mode.SHARE), "close during resolver query discards late result");
        Fake interrupted = single(); LocalAgentFileShare cancelled = new LocalAgentFileShare(interrupted, "file.pdf", "application/pdf", 1L);
        Prepared action = cancelled.prepare("example.receiver", Mode.SHARE);
        interrupted.afterQuery = () -> Thread.currentThread().interrupt();
        try { rejectState(() -> action.open(null), "interruption during final resolution stops handoff"); }
        finally { Thread.interrupted(); }
        check(interrupted.opens.isEmpty(), "cancelled final resolver result does not start receiver");
    }

    private static void bounds() throws Exception {
        Fake backend = new Fake(); for (int i = 0; i < 45; i++) backend.add(Mode.SHARE, "application/pdf", String.format(Locale.ROOT, "Receiver %02d", i), "example.app" + i, "Receive");
        LocalAgentFileShare document = new LocalAgentFileShare(backend, "file.pdf", "application/pdf", 1L);
        int total = 0;
        for (int page = 1; page <= 3; page++) {
            JSONObject value = new JSONObject(document.search("", Mode.SHARE, page)); JSONArray apps = value.getJSONArray("apps"); total += apps.length();
            check(value.getInt("total") == 45 && apps.length() == (page == 3 ? 5 : 20), "stable bounded candidate page " + page);
            check(value.toString().length() < 15000, "complete JSON under tool limit");
            check(page == 3 ? value.isNull("next_page") : value.getInt("next_page") == page + 1, "explicit next page " + page);
        }
        check(total == 45 && backend.queries.size() == 1, "pagination includes all apps without repeated enumeration");
        reject(() -> document.search("", Mode.SHARE, 0), "zero page rejected");
        reject(() -> document.search("", Mode.SHARE, Integer.MAX_VALUE), "huge page rejected before integer narrowing");
        reject(() -> document.search("", null, 1), "null mode rejected");
        reject(() -> document.search(repeat('x', 121), Mode.SHARE, 1), "query bound");
        reject(() -> document.search("x\ncommand", Mode.SHARE, 1), "query controls rejected");
        for (String invalid : new String[] {null, "", "example.receiver/Receive", "../file", "*", "https://example.com"})
            reject(() -> document.prepare(invalid, Mode.SHARE), "target cannot be URI, path or component");
    }

    private static Fake single() { Fake value = new Fake(); value.add(Mode.SHARE, "application/pdf", "Receiver", "example.receiver", "Receive"); return value; }
    static final class Row {
        final Mode mode; final String mime; final Target target;
        Row(Mode mode, String mime, Target target) { this.mode = mode; this.mime = mime; this.target = target; }
    }
    static final class Fake implements Backend {
        final List<Row> rows = new ArrayList<>(); final List<String> queries = new ArrayList<>(), opens = new ArrayList<>();
        String mime = "application/pdf"; boolean readable = true, ignoreExact; Runnable afterQuery;
        public String ownPackage() { return "local.ai.anywhere"; }
        void add(Mode mode, String mime, String label, String pkg, String component) { rows.add(new Row(mode, mime, new Target(label, pkg, component, true))); }
        public void validate(String expected) { if (!readable || !mime.equals(expected)) throw new IllegalStateException("selected document changed"); }
        public List<Target> targets(Mode mode, String mime, String exact) {
            queries.add(mode + "|" + mime + "|" + exact); List<Target> found = new ArrayList<>();
            for (Row row : rows) if (row.mode == mode && row.mime.equals(mime) && (ignoreExact || exact == null || exact.equals(row.target.packageName))) found.add(row.target);
            if (afterQuery != null) afterQuery.run(); return found;
        }
        public void open(Activity activity, Mode mode, String mime, String exact, String component) { opens.add(mode + "|" + mime + "|" + exact + "|" + component); }
    }
    private static String repeat(char c, int count) { char[] values = new char[count]; Arrays.fill(values, c); return new String(values); }
    private static void reject(Action action, String name) throws Exception { try { action.run(); throw new AssertionError(name); } catch (IllegalArgumentException expected) { checks++; } }
    private static void rejectState(Action action, String name) throws Exception { try { action.run(); throw new AssertionError(name); } catch (IllegalStateException expected) { checks++; } }
    private static void rejectIo(Action action, String name) throws Exception { try { action.run(); throw new AssertionError(name); } catch (IOException expected) { checks++; } }
    private static void check(boolean value, String name) { if (!value) throw new AssertionError(name); checks++; }
}
