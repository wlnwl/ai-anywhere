package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

public final class SessionPagesTest {
    public static void main(String[] args) throws Exception {
        SessionPages pages = new SessionPages();
        JSONObject first = pages.begin("first", "", false);
        check(first.getBoolean("paginated") && !first.has("cursor") && !first.has("cwd"), "global first page");
        pages.receive(page("next", row("a", "C:\\A"), row("b", "/work")));
        check(pages.rows.length() == 2 && pages.nextCursor.equals("next"), "show first page");
        check(pages.begin("more", "", true).getString("cursor").equals("next"), "request next page");
        check(pages.begin("double tap", "", true) == null && pages.isCurrent("more"), "double tap ignored");
        pages.fail("offline");
        check(pages.rows.length() == 2 && pages.begin("retry", "", true).getString("cursor").equals("next"), "retry same page");
        pages.receive(page(null, row("b", "/work"), row("c", "/older"), row("c", "/older")));
        check(pages.rows.length() == 3 && pages.rows.getJSONObject(2).getString("id").equals("c"), "stable order and deduplication");
        check(pages.nextCursor.isEmpty() && pages.begin("past end", "", true) == null, "JSON null ends pagination");

        pages.begin("refresh", "", false);
        pages.receive(page("old", row("fresh", "C:\\A")));
        pages.begin("old response", "", true);
        String project = "C:\\A";
        JSONObject scoped = pages.begin("project", project, false);
        check(scoped.getString("cwd").equals(project) && !scoped.has("cursor"), "scope sent on first page");
        check(pages.rows.length() == 0 && !pages.isCurrent("old response") && pages.isCurrent("project"), "switch clears rows and invalidates pending page");
        pages.receive(page("older", row("long", "\\\\?\\C:\\a\\"), row("wrong", "C:\\AB")));
        check(pages.rows.length() == 1 && pages.rows.getJSONObject(0).getString("id").equals("long"), "legacy cwd filter handles Windows aliases");
        JSONObject older = pages.begin("page2", project, true);
        check(older.getString("cwd").equals(project) && older.getString("cursor").equals("older"), "scope retained on later pages");
        pages.begin("refresh scoped", project, false);
        check(!pages.isCurrent("page2") && pages.rows.length() == 1, "refresh supersedes pending append and keeps previous rows until success");
        pages.receive(new JSONObject().put("sessions", new JSONArray().put(row("legacy", "c:/a"))));
        check(pages.rows.length() == 1 && pages.nextCursor.isEmpty(), "legacy unpaginated response");
        pages.begin("disconnect", project, false);
        pages.cancel();
        check(!pages.isCurrent("disconnect") && pages.rows.length() == 1, "disconnect invalidates request and keeps cache");
        pages.begin("linux", "/Repo", false);
        pages.receive(page("repeat", row("case sensitive", "/repo")));
        pages.begin("repeat", "/Repo", true);
        pages.receive(page("repeat", row("right", "/Repo/")));
        check(pages.rows.length() == 1 && pages.nextCursor.isEmpty(), "case-sensitive scope and stuck cursor");
        System.out.println("SessionPagesTest passed");
    }

    private static JSONObject row(String id, String cwd) throws Exception {
        return new JSONObject().put("id", id).put("cwd", cwd);
    }

    private static JSONObject page(String cursor, JSONObject... entries) throws Exception {
        JSONArray rows = new JSONArray();
        for (JSONObject row : entries) rows.put(row);
        return new JSONObject().put("sessions", rows).put("nextCursor", cursor == null ? JSONObject.NULL : cursor);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
