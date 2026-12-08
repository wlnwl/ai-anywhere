package local.ai.anywhere;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class UpdateReleaseTest {
    private static final Set<String> SIGNERS = new HashSet<>(Arrays.asList("A", "B"));

    public static void main(String[] args) throws Exception {
        JSONObject ten = release("0.8.10");
        UpdateRelease v = UpdateRelease.parse(ten);
        check(v.newerThan("0.8.9") && !v.newerThan("0.8.11") && !v.newerThan("0.8.10"), "semantic version");
        check(!v.newerThan("0.8.9-preview") && !v.newerThan(null), "unknown installed version");
        check(UpdateRelease.parse(release("01.8.11")) == null
                && UpdateRelease.parse(release("0.8.11-beta")) == null, "canonical stable tag");
        check(UpdateRelease.parse(release("0.8.11").put("draft", true)) == null
                && UpdateRelease.parse(release("0.8.11").put("prerelease", true)) == null, "public stable release only");
        JSONObject wrongAsset = release("1.0.0");
        wrongAsset.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://example.com/AIAnywhere.apk");
        check(UpdateRelease.parse(wrongAsset) == null, "same repo, tag and filename required");
        JSONObject malformed = release("3.0.0");
        malformed.getJSONArray("assets").getJSONObject(0).put("digest", "sha256:no");
        check(UpdateRelease.parse(malformed) == null, "malformed advertised digest");
        JSONObject noAsset = release("4.0.0").put("assets", new JSONArray());
        JSONArray mixed = new JSONArray().put(release("8.0.0").put("tag_name", "relay-v8.0.0"))
                .put(release("0.8.9")).put(wrongAsset).put(noAsset).put(ten);
        UpdateRelease best = UpdateRelease.newest(mixed, null);
        check(best.version.equals("0.8.10") && best.size == 500, "select highest compatible Android asset");
        check(UpdateRelease.newest(new JSONArray().put(release("0.7.3")), best) == best, "pagination keeps best");
        check(UpdateRelease.newest(new JSONArray().put(release("0.10.0")), best).version.equals("0.10.0"), "newer release on a later page");
        UpdateRelease.verifyArchive("0.8.10", "app", "app", "0.8.10", 36L, 37L, SIGNERS, new HashSet<>(Arrays.asList("B", "A")));
        reject("other", "0.8.10", 37, SIGNERS);
        reject("app", "0.8.11", 37, SIGNERS);
        reject("app", "0.8.10", 36, SIGNERS);
        reject("app", "0.8.10", 35, SIGNERS);
        reject("app", "0.8.10", 37, Collections.singleton("A"));
        reject("app", "0.8.10", 37, Collections.singleton("C"));
        reject("app", "0.8.10", 37, Collections.emptySet());
        System.out.println("UpdateReleaseTest passed");
    }

    private static void reject(String name, String version, long code, Set<String> signers) throws Exception {
        try { UpdateRelease.verifyArchive("0.8.10", "app", name, version, 36L, code, SIGNERS, signers); }
        catch (IOException expected) { return; }
        throw new AssertionError("accepted mismatched archive");
    }

    private static JSONObject release(String version) throws Exception {
        String tag = "android-v" + version;
        return new JSONObject().put("tag_name", tag).put("draft", false).put("prerelease", false)
                .put("assets", new JSONArray().put(new JSONObject().put("name", "AIAnywhere.apk").put("size", 500)
                        .put("browser_download_url", "https://github.com/wlnwl/ai-anywhere/releases/download/" + tag + "/AIAnywhere.apk")));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
