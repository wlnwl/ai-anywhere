package local.ai.anywhere;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One device's session catalog, populated as the drawer requests pages. */
final class SessionPages {
    JSONArray rows = new JSONArray();
    String scope = "", nextCursor = "", error = "";
    private final Set<String> ids = new HashSet<>();
    private String requestId = "", requestedCursor = "";

    JSONObject begin(String id, String cwd, boolean more) throws JSONException {
        if (more && (loading() || nextCursor.isEmpty() || !scope.equals(cwd))) return null;
        if (!scope.equals(cwd)) {
            rows = new JSONArray();
            ids.clear();
            nextCursor = "";
            scope = cwd;
        }
        requestId = id;
        requestedCursor = more ? nextCursor : "";
        error = "";
        JSONObject payload = new JSONObject().put("paginated", true);
        if (!cwd.isEmpty()) payload.put("cwd", cwd);
        if (more) payload.put("cursor", requestedCursor);
        return payload;
    }

    boolean loading() { return !requestId.isEmpty(); }
    boolean isCurrent(String id) { return loading() && requestId.equals(id); }
    boolean firstPage() { return requestedCursor.isEmpty(); }

    void cancel() {
        requestId = "";
        error = "";
    }

    void fail(String message) {
        requestId = "";
        error = message;
    }

    void receive(JSONObject page) {
        JSONArray sessions = page.optJSONArray("sessions");
        if (sessions == null) {
            fail("电脑返回的会话列表不完整，请刷新重试。");
            return;
        }
        if (firstPage()) {
            rows = new JSONArray();
            ids.clear();
        }
        String project = projectKey(scope);
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject row = sessions.optJSONObject(i);
            if (row == null || row.isNull("id")) continue;
            String id = row.optString("id");
            // Older connectors ignore cwd and return an unfiltered first page.
            if (!project.isEmpty() && !project.equals(projectKey(row.optString("cwd")))) continue;
            if (!id.isEmpty() && ids.add(id)) rows.put(row);
        }
        String next = page.isNull("nextCursor") ? "" : page.optString("nextCursor");
        nextCursor = next.equals(requestedCursor) ? "" : next;
        cancel();
    }

    private static String projectKey(String cwd) {
        String path = cwd.replace('\\', '/');
        if (path.regionMatches(true, 0, "//?/UNC/", 0, 8)) path = "//" + path.substring(8);
        else if (path.startsWith("//?/")) path = path.substring(4);
        int end = path.length();
        while (end > 1 && path.charAt(end - 1) == '/') end--;
        path = path.substring(0, end);
        return (path.length() >= 2 && path.charAt(1) == ':') || path.startsWith("//")
                ? path.toLowerCase(Locale.ROOT) : path;
    }
}
