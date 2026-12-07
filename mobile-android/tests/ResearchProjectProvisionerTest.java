package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

public final class ResearchProjectProvisionerTest {
    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        JSONObject legacy = ResearchProjectProvisioner.createPayload().put("id", "legacy-web-id");
        JSONObject unrelated = new JSONObject().put("id", "unrelated").put("name", ResearchProjectProvisioner.NAME);
        JSONObject source = new JSONObject().put("id", "source").put("members", new JSONArray()
            .put(new JSONObject().put("deviceId", "agy").put("workspace", "/approved").put("enabled", true))
            .put(new JSONObject().put("deviceId", "unbound").put("workspace", "/old").put("enabled", true)));
        JSONObject directory = new JSONObject().put("projects", new JSONArray().put(unrelated).put(legacy).put(source));
        check(ResearchProjectProvisioner.find(directory, "unrelated") == legacy, "same name does not attach an unrelated group");
        JSONObject project = ResearchProjectProvisioner.createPayload().put("id", ResearchProjectProvisioner.CREATE_ID);
        JSONObject wrongRoom = new JSONObject().put("id", ResearchProjectProvisioner.CREATE_ID).put("name", "Another project");
        directory.getJSONArray("projects").put(wrongRoom);
        check(ResearchProjectProvisioner.find(directory, ResearchProjectProvisioner.CREATE_ID) == legacy, "a conflicting reserved ID is never provisioned");
        directory.getJSONArray("projects").put(project);
        check(ResearchProjectProvisioner.find(directory, "legacy-web-id") == project, "stable project ID wins across clients");

        project.put("members", new JSONArray().put(new JSONObject().put("deviceId", "api:dot-a").put("enabled", true)));
        JSONArray catalog = new JSONArray();
        for (String id : new String[] {"api:dot-a", "api:dot-b", "api:cue", "api:longcat", "agy", "remote", "unbound"}) {
            catalog.put(new JSONObject().put("id", id).put("name", id.startsWith("api:dot") ? "Dot" : id).put("online", false));
        }
        catalog.getJSONObject(5).put("reusableWorkspace", new JSONObject().put("workspace", "/remote").put("projectId", "remote-project"));
        catalog.getJSONObject(6).put("reusableWorkspace", JSONObject.NULL);
        directory.put("agentCatalog", catalog);
        JSONArray missing = ResearchProjectProvisioner.missingMembers(directory, project);
        check(missing.length() == 5, "only new eligible routes");
        check(missing.getJSONObject(0).getString("deviceId").equals("api:dot-b"), "same-name account kept");
        check(missing.getJSONObject(2).getString("workspace").isEmpty(), "API channel without filesystem access");
        check(missing.getJSONObject(3).getString("reuseWorkspaceFrom").equals("source"), "older relay's approved directory");
        check(missing.getJSONObject(4).getString("workspace").equals("/remote"), "offline approved native worker");
        JSONArray unbound = ResearchProjectProvisioner.unboundMembers(directory, project);
        check(unbound.length() == 1 && unbound.getJSONObject(0).getString("id").equals("unbound"),
            "a rotated key never inherits another identity's workspace");
        System.out.println("ResearchProjectProvisionerTest passed");
    }
}
