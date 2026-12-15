package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs in a dedicated JVM. All HTTPS traffic is intercepted without using a network or TLS secrets. */
public final class AppUpdatesTest {
    private static final AppUpdates.DownloadProgress IGNORE = (github, received) -> {};
    private static final String ORIGIN = "https://relay.example:8443";
    private static final String META = ORIGIN + "/downloads/android/latest.json";
    private static final String APK = ORIGIN + "/downloads/android/android-v0.9.3/AIAnywhere.apk";
    private static final String PUBLIC = "https://github.com/wlnwl/ai-anywhere/releases/download/android-v0.9.3/AIAnywhere.apk";
    private static final byte[] BYTES = {5, 4, 3, 2, 1};
    private static final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    private static final List<String> requests = new CopyOnWriteArrayList<>();
    private static final List<String> violations = new CopyOnWriteArrayList<>();
    private static volatile String redirect;
    private static volatile String slow;
    private static final String ASSET = "https://release-assets.githubusercontent.com/github-production-release-asset/file?sig=fixture";
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message + " " + requests);
    }

    private static JSONObject metadata(String version, long size, String digest) throws Exception {
        String tag = "android-v" + version;
        return new JSONObject().put("tag_name", tag).put("draft", false).put("prerelease", false)
                .put("assets", new JSONArray().put(new JSONObject().put("name", "AIAnywhere.apk")
                        .put("size", size).put("digest", digest)
                        .put("browser_download_url", "https://github.com/wlnwl/ai-anywhere/releases/download/" + tag + "/AIAnywhere.apk")));
    }

    private static byte[] json(Object value) {
        return value.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { return new Response(url); }
        } : null);
        StringBuilder hash = new StringBuilder("sha256:");
        for (byte b : MessageDigest.getInstance("SHA-256").digest(BYTES)) hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        String digest = hash.toString();
        JSONObject current = metadata("0.9.3", BYTES.length, digest);
        routes.put(UpdateRelease.LATEST, json(current));
        check(AppUpdates.matchesScope(ORIGIN, "", ORIGIN, "a"), "foreground check before initial sign-in");
        check(AppUpdates.matchesScope(ORIGIN, "a", ORIGIN, "a"), "unchanged account");
        check(!AppUpdates.matchesScope(ORIGIN, "a", ORIGIN, "b"), "do not reuse another account's check");
        check(!AppUpdates.matchesScope(ORIGIN, "a", ORIGIN, ""), "logged out");
        check(!AppUpdates.matchesScope(ORIGIN, "a", "https://relay.example", "a"), "origin includes port");
        check(AppUpdates.latest("").relayUrl == null && requests.equals(Collections.singletonList(UpdateRelease.LATEST)), "GitHub only");
        for (String invalid : Arrays.asList("http://relay.example", "https://name@relay.example", ORIGIN + "#fixture", ORIGIN + "?pair=fixture")) {
            requests.clear();
            check(AppUpdates.latest(invalid).relayUrl == null && requests.equals(Collections.singletonList(UpdateRelease.LATEST)),
                    "reject non-HTTPS and credentials before opening the relay");
        }
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "old relay without downloads");
        routes.put(META, json("<html>SPA fallback</html>"));
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "HTML is not release metadata");
        routes.put(META, json(metadata("0.9.2", BYTES.length, digest)));
        UpdateRelease official = AppUpdates.latest(ORIGIN);
        check(official.url.equals(PUBLIC) && official.relayUrl == null, "stale mirror");
        routes.put(META, json(metadata("0.9.3", BYTES.length, null)));
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "no digest on relay");
        routes.put(META, json(metadata("0.9.3", BYTES.length + 1, digest)));
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "conflicting size");
        routes.put(META, json(metadata("0.9.3", BYTES.length, "sha256:" + String.format(Locale.ROOT, "%064d", 0))));
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "conflicting SHA-256");
        check(UpdateRelease.fromRelay(metadata("0.9.3", 256L * 1024 * 1024 + 1, digest), ORIGIN) == null, "relay size limit");
        routes.put(META, json(current.put("url", "https://unknown.example/fake.apk")));
        UpdateRelease release = AppUpdates.latest(ORIGIN);
        check(APK.equals(release.relayUrl) && PUBLIC.equals(release.url), "exact mirror and fallback paths");
        routes.put(UpdateRelease.LATEST, json(metadata("0.9.3", BYTES.length, null)));
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "cannot corroborate legacy official asset");
        routes.put(UpdateRelease.LATEST, json(metadata("0.9.2", BYTES.length, digest)));
        check(APK.equals(AppUpdates.latest(ORIGIN).relayUrl), "newer mirror");
        routes.put(UpdateRelease.LATEST, json(current));
        redirect = META;
        check(AppUpdates.latest(ORIGIN).relayUrl == null && !requests.contains("https://unknown.example/fake.apk"), "no metadata redirects");
        redirect = null;
        requests.clear();
        CookieHandler.setDefault(new CookieManager());
        try {
            check(AppUpdates.latest(ORIGIN).relayUrl == null && !requests.contains(META), "no ambient relay cookies");
        } finally { CookieHandler.setDefault(null); }
        long start = System.nanoTime();
        slow = UpdateRelease.LATEST;
        check(APK.equals(AppUpdates.latest(ORIGIN).relayUrl), "use relay even when GitHub hangs");
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        check(millis < 4500, "do not wait through the slow host timeout");
        slow = META;
        start = System.nanoTime();
        check(AppUpdates.latest(ORIGIN).relayUrl == null, "use official release even when mirror hangs");
        long mirrorMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        check(mirrorMillis < 4500, "do not wait through the slow mirror timeout");
        slow = null;
        routes.remove(UpdateRelease.LATEST);
        check(APK.equals(AppUpdates.latest(ORIGIN).relayUrl), "GitHub offline");
        routes.remove(META);
        try { AppUpdates.latest(ORIGIN); throw new AssertionError("both unavailable must not report up-to-date"); }
        catch (IOException expected) { check(true, "both sources unavailable"); }
        routes.put(UpdateRelease.LATEST, json(new JSONObject().put("tag_name", "other-release")));
        routes.put(UpdateRelease.LIST + "?per_page=30&page=1", json(new JSONArray().put(current)));
        check(AppUpdates.latest(ORIGIN).url.equals(PUBLIC), "preserve official release pagination");

        File part = File.createTempFile("app-updates-", ".part");
        try {
            routes.put(APK, BYTES);
            routes.put(PUBLIC, BYTES);
            requests.clear();
            List<String> events = new java.util.ArrayList<>();
            AppUpdates.DownloadProgress progress = (github, received) ->
                    events.add((github ? "github:" : "mirror:") + received);
            AppUpdates.transfer(release, part, progress);
            check(events.equals(Arrays.asList("mirror:0", "mirror:5")), "mirror start and verified end");
            check(AppUpdates.downloadStatus(false, 1048576, 4194304).equals("本站 · 25%\n1.0 / 4.0 MB"), "real units");
            check(AppUpdates.downloadStatus(true, 42, 85).startsWith("GitHub · 49%"), "round progress down");
            check(AppUpdates.downloadStatus(true, 5, 5).contains("正在校验"), "report verification separately");
            check(requests.equals(Collections.singletonList(APK)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())), "fast mirror only");
            redirect = APK;
            fallback(release, part, "no APK redirects from mirror");
            redirect = null;
            routes.remove(APK);
            fallback(release, part, "mirror missing");
            routes.put(APK, new byte[]{1, 2});
            fallback(release, part, "mirror truncated");
            events.clear();
            AppUpdates.transfer(release, part, progress);
            check(events.equals(Arrays.asList("mirror:0", "mirror:2", "github:0", "github:5")),
                    "restart the count on a new source");
            routes.put(APK, new byte[]{1, 2, 3, 4, 5, 6});
            fallback(release, part, "mirror too large");
            routes.put(APK, new byte[]{1, 2, 3, 4, 5});
            fallback(release, part, "mirror checksum mismatch");
            routes.put(PUBLIC, new byte[]{0, 0, 0, 0, 0});
            events.clear();
            try { AppUpdates.transfer(release, part, progress); throw new AssertionError("invalid fallback body"); }
            catch (IOException expected) { check(expected.getMessage().contains("SHA-256"), "corrupt on both"); }
            check(events.equals(Arrays.asList("mirror:0", "github:0")), "bad digest never shows success");
            redirect = PUBLIC;
            requests.clear();
            try { AppUpdates.transfer(release, part, IGNORE); throw new AssertionError("external fallback redirect"); }
            catch (IOException expected) { check(!requests.contains("https://unknown.example/fake.apk"), "reject external redirects"); }
            routes.put(ASSET, BYTES);
            requests.clear();
            AppUpdates.transfer(official, part, IGNORE);
            check(requests.equals(Arrays.asList(PUBLIC, ASSET)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())),
                    "GitHub release asset redirect still works");
            redirect = null;
            requests.clear();
            Thread.currentThread().interrupt();
            try { AppUpdates.transfer(release, part, IGNORE); throw new AssertionError("cancelled"); }
            catch (IOException expected) { check(requests.isEmpty(), "cancel suppresses both requests"); }
            finally { Thread.interrupted(); }
        } finally { Files.deleteIfExists(part.toPath()); }
        check(violations.isEmpty(), "credential or redirect leak " + violations);
        System.out.println("AppUpdatesTest: " + checks + " checks passed. Simulated 10 s stalls, GitHub slow: "
                + millis + " ms, mirror slow: " + mirrorMillis + " ms.");
    }

    private static void fallback(UpdateRelease release, File part, String message) throws Exception {
        requests.clear();
        AppUpdates.transfer(release, part, IGNORE);
        check(requests.equals(Arrays.asList(APK, PUBLIC)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())), message);
    }

    private static final class Response extends HttpsURLConnection {
        Response(URL url) { super(url); }
        public int getResponseCode() throws IOException {
            String target = url.toString();
            requests.add(target);
            if (getInstanceFollowRedirects() || getUseCaches() || getRequestProperty("Cookie") != null
                    || getRequestProperty("Authorization") != null || url.getUserInfo() != null
                    || (target.startsWith(ORIGIN) && !target.equals(META) && !target.equals(APK))) violations.add(target);
            if (target.equals(redirect)) return 302;
            if (target.equals(slow)) {
                try { new CountDownLatch(1).await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { throw new IOException("interrupted"); }
                throw new IOException("timeout");
            }
            return routes.containsKey(target) ? 200 : 404;
        }
        public String getHeaderField(String name) { return routes.containsKey(ASSET) ? ASSET : "https://unknown.example/fake.apk"; }
        public InputStream getInputStream() { return new ByteArrayInputStream(routes.get(url.toString())); }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        public String getCipherSuite() { return ""; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
    }
}
