package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Maps the relay's shared project and route IDs to the research room's membership. */
final class ResearchProjectProvisioner {
    static final String NAME = "资料聊天室";
    static final String CONTEXT = "团队共同查资料、核对来源并整理结论。引用资料时请附可打开的来源链接。";
    static final String CREATE_ID = "84e9256c-7ec3-560c-8025-a14fcca6f6e2";

    static JSONObject createPayload() {
        try {
            return new JSONObject().put("name", NAME).put("context", CONTEXT).put("createId", CREATE_ID);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static JSONObject find(JSONObject directory, String rememberedProjectId) {
        JSONArray projects = array(directory, "projects");
        JSONObject fallback = null;
        for (int i = 0; i < projects.length(); i++) {
            JSONObject row = projects.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id");
            if (!id.isEmpty() && NAME.equals(row.optString("name")) && CONTEXT.equals(row.optString("context"))) {
                if (CREATE_ID.equals(id)) return row;
                if (id.equals(rememberedProjectId) || fallback == null) fallback = row;
            }
        }
        return fallback;
    }

    static List<JSONObject> courtRooms(JSONObject directory) {
        List<JSONObject> result = new ArrayList<>();
        JSONArray projects = array(directory, "projects");
        for (int i = 0; i < projects.length(); i++) {
            JSONObject room = projects.optJSONObject(i);
            if (room == null || room.optString("id").isEmpty()) continue;
            JSONObject coordinator = room.optJSONObject("coordinatorRoom");
            if (coordinator != null && "three-provinces".equals(coordinator.optString("template"))) result.add(room);
        }
        return result;
    }

    static JSONObject findCourt(List<JSONObject> rooms, String rememberedId) {
        for (JSONObject room : rooms) if (rememberedId.equals(room.optString("id"))) return room;
        return rememberedId.isEmpty() && rooms.size() == 1 ? rooms.get(0) : null;
    }

    static String replyName(JSONObject project, JSONObject task, String fallback) {
        String snapshot = task.optString("roomAgentName", "");
        String botId = task.optString("roomBotId", "");
        if (!botId.isEmpty()) {
            JSONArray bots = array(project, "bots");
            for (int i = 0; i < bots.length(); i++) {
                JSONObject bot = bots.optJSONObject(i);
                if (bot == null || !botId.equals(bot.optString("id"))) continue;
                String name = bot.optString("name");
                if (!name.isEmpty() && (snapshot.isEmpty() || name.startsWith(snapshot + "（")
                        || name.startsWith(snapshot + " ("))) return name;
                break;
            }
        }
        return snapshot.isEmpty() ? fallback : snapshot;
    }

    static JSONArray missingMembers(JSONObject directory, JSONObject project) {
        return membership(directory, project, false);
    }

    static JSONArray unboundMembers(JSONObject directory, JSONObject project) {
        return membership(directory, project, true);
    }

    private static JSONArray membership(JSONObject directory, JSONObject project, boolean onlyUnbound) {
        JSONArray result = new JSONArray();
        if (project == null || project.optString("id").isEmpty()) return result;
        Set<String> attached = new HashSet<>();
        JSONArray members = array(project, "members");
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            if (member != null && member.optBoolean("enabled")) attached.add(member.optString("deviceId"));
        }
        JSONArray catalog = array(directory, "agentCatalog");
        for (int i = 0; i < catalog.length(); i++) {
            JSONObject agent = catalog.optJSONObject(i);
            String id = agent == null ? "" : agent.optString("id");
            if (id.isEmpty() || !attached.add(id)) continue;
            boolean api = id.startsWith("api:");
            JSONObject source = api ? null : workspaceFor(agent, directory);
            if (!api && source == null) {
                if (onlyUnbound) result.put(agent);
                continue;
            }
            if (onlyUnbound) continue;
            try {
                JSONObject payload = new JSONObject().put("projectId", project.optString("id"))
                    .put("deviceId", id).put("enabled", true).put("workspace", api ? "" : source.getString("workspace"));
                if (source != null) payload.put("reuseWorkspaceFrom", source.getString("projectId"));
                result.put(payload);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
        return result;
    }

    private static JSONArray array(JSONObject object, String key) {
        JSONArray rows = object == null ? null : object.optJSONArray(key);
        return rows == null ? new JSONArray() : rows;
    }

    private static JSONObject workspaceFor(JSONObject agent, JSONObject directory) {
        // New relays report only workspace bindings for this approved connector identity.
        if (agent.has("reusableWorkspace")) return agent.optJSONObject("reusableWorkspace");
        // Older relays expose the workspace only on the projects that already use it.
        String id = agent.optString("id");
        JSONArray projects = array(directory, "projects");
        for (int i = 0; i < projects.length(); i++) {
            JSONObject project = projects.optJSONObject(i);
            if (project == null || project.optString("id").isEmpty()) continue;
            JSONArray members = array(project, "members");
            for (int j = 0; j < members.length(); j++) {
                JSONObject member = members.optJSONObject(j);
                if (member != null && member.optBoolean("enabled") && id.equals(member.optString("deviceId"))
                        && !member.optString("workspace").isEmpty()) {
                    try {
                        return new JSONObject().put("projectId", project.getString("id")).put("workspace", member.getString("workspace"));
                    } catch (JSONException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
        return null;
    }
}
