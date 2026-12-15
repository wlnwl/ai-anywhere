package local.ai.anywhere;

import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class UpdateRelease {
    static final String LIST = "https://api.github.com/repos/wlnwl/ai-anywhere/releases";
    static final String LATEST = LIST + "/latest";
    static final String RELAY_PATH = "/downloads/android/";
    static final Pattern VERSION = Pattern.compile("(?:0|[1-9][0-9]{0,8})(?:\\.(?:0|[1-9][0-9]{0,8})){2}");
    final String version, url, digest, relayUrl;
    final long size;

    private UpdateRelease(String version, String url, String digest, long size, String relayUrl) {
        this.version = version;
        this.url = url;
        this.digest = digest;
        this.size = size;
        this.relayUrl = relayUrl;
    }

    static boolean isAndroidStable(JSONObject release) {
        String tag = release.optString("tag_name");
        return !release.optBoolean("draft", true) && !release.optBoolean("prerelease", true)
                && tag.startsWith("android-v") && VERSION.matcher(tag.substring(9)).matches();
    }

    static UpdateRelease newest(JSONArray releases, UpdateRelease best) {
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release == null) continue;
            UpdateRelease candidate = parse(release);
            if (candidate != null && (best == null || candidate.newerThan(best.version))) best = candidate;
        }
        return best;
    }

    static UpdateRelease parse(JSONObject release) {
        if (!isAndroidStable(release)) return null;
        String tag = release.optString("tag_name");
        String url = "https://github.com/wlnwl/ai-anywhere/releases/download/" + tag + "/AIAnywhere.apk";
        JSONArray assets = release.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !"AIAnywhere.apk".equals(asset.optString("name"))
                    || !url.equals(asset.optString("browser_download_url")) || asset.optLong("size") <= 0) continue;
            String digest = asset.isNull("digest") ? "" : asset.optString("digest");
            if (!digest.isEmpty() && !digest.matches("sha256:[a-fA-F0-9]{64}")) continue;
            return new UpdateRelease(tag.substring(9), url, digest, asset.optLong("size"), null);
        }
        return null;
    }

    static UpdateRelease fromRelay(JSONObject release, String origin) {
        UpdateRelease stable = parse(release);
        if (stable == null || stable.digest.isEmpty() || stable.size > 256L * 1024 * 1024) return null;
        // Keep the fixed GitHub URL for fallback. Never accept a mirror URL from JSON.
        return new UpdateRelease(stable.version, stable.url, stable.digest, stable.size,
                origin + RELAY_PATH + "android-v" + stable.version + "/AIAnywhere.apk");
    }

    static UpdateRelease select(UpdateRelease github, UpdateRelease relay) throws IOException {
        if (github == null && relay == null) throw new IOException("无法获取正式版信息，请检查网络后重试。");
        if (github == null) return relay;
        if (relay == null || github.newerThan(relay.version)) return github;
        if (github.version.equals(relay.version)
                && (github.size != relay.size || !github.digest.equalsIgnoreCase(relay.digest))) return github;
        return relay;
    }

    boolean newerThan(String installed) {
        if (installed == null || !VERSION.matcher(installed).matches()) return false;
        String[] current = installed.split("\\."), next = version.split("\\.");
        for (int i = 0; i < 3; i++) {
            int comparison = Integer.compare(Integer.parseInt(next[i]), Integer.parseInt(current[i]));
            if (comparison != 0) return comparison > 0;
        }
        return false;
    }

    static void verifyArchive(String version, String installedPackage, String archivePackage, String archiveVersion,
            long installedCode, long archiveCode, Set<?> installedSigners, Set<?> archiveSigners) throws IOException {
        if (!installedPackage.equals(archivePackage)) throw new IOException("安装包名称与本应用不一致。");
        if (!version.equals(archiveVersion) || archiveCode <= installedCode) throw new IOException("安装包版本不匹配或没有升高。");
        if (installedSigners.isEmpty() || !installedSigners.equals(archiveSigners)) throw new IOException("安装包签名与当前应用不一致。");
    }
}
