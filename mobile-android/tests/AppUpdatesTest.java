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
    private static String rangeReply = "bytes 2-4/5", ifRange;
    private static int rangeStatus = 206;
    private static byte[] rangeBody = Arrays.copyOfRange(BYTES, 2, 5);
    private static boolean dropRead, blockRange;
    private static final List<String> ranges = new CopyOnWriteArrayList<>();
    private static CountDownLatch blocked;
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

    private static String digest(byte[] bytes) throws Exception {
        StringBuilder hash = new StringBuilder("sha256:");
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hash.toString();
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { return new Response(url); }
        } : null);
        String digest = digest(BYTES);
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
            AppUpdates.DownloadProgress progress = new AppUpdates.DownloadProgress() {
                public void report(boolean github, long received) { events.add((github ? "github:" : "mirror:") + received); }
                public void resuming(long received) { events.add("resume:" + received); }
            };
            AppUpdates.transfer(release, part, progress);
            check(events.equals(Arrays.asList("mirror:0", "mirror:5")), "mirror start and verified end");
            check(AppUpdates.downloadStatus(false, 1048576, 4194304).equals("本站 · 25%\n1.0 / 4.0 MB"), "real units");
            check(AppUpdates.downloadStatus(true, 42, 85).startsWith("GitHub · 49%"), "round progress down");
            check(AppUpdates.downloadStatus(true, 5, 5).contains("正在校验"), "report verification separately");
            check(requests.equals(Collections.singletonList(APK)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())), "fast mirror only");
            cancelDuringTransfer(release, part, false);
            routes.put(APK, Arrays.copyOf(BYTES, 2));
            requests.clear();
            events.clear();
            AppUpdates.transfer(release, part, progress);
            check(requests.equals(Arrays.asList(APK, APK)) && ranges.equals(Collections.singletonList("bytes=2-")),
                    "resume the interrupted mirror once, without GitHub");
            check(("\"" + digest.substring(7) + "\"").equals(ifRange) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())),
                    "pin the mirror's strong ETag and retain the actual prefix");
            check(events.equals(Arrays.asList("mirror:0", "mirror:2", "resume:2", "mirror:5")), "continue progress after early EOF");
            dropRead = true;
            cancelDuringTransfer(release, part, true);
            requests.clear();
            AppUpdates.transfer(release, part, IGNORE);
            check(requests.equals(Arrays.asList(APK, APK)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())),
                    "resume a socket read failure and allow immediate retry after cancel");
            dropRead = false;

            requests.clear();
            AppUpdates.transfer(release, part, new AppUpdates.DownloadProgress() {
                public void report(boolean github, long received) {}
                public void resuming(long received) {
                    try { Files.write(part.toPath(), new byte[]{0, 0}); }
                    catch (IOException error) { throw new AssertionError(error); }
                }
            });
            check(requests.equals(Arrays.asList(APK, APK, PUBLIC)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())),
                    "rehash the on-disk prefix and replace corrupt data with a clean official download");
            for (String invalid : Arrays.asList(null, "bytes 1-4/5", "bytes 2-3/5", "bytes 2-4/6")) {
                rangeReply = invalid;
                fallback(release, part, true, "reject a mismatched 206 range: " + invalid);
            }
            rangeReply = "bytes 2-4/5";
            rangeStatus = 416;
            fallback(release, part, true, "unsatisfiable range");
            rangeStatus = 200;
            rangeBody = BYTES;
            events.clear();
            requests.clear();
            AppUpdates.transfer(release, part, progress);
            check(requests.equals(Arrays.asList(APK, APK)) && Arrays.equals(BYTES, Files.readAllBytes(part.toPath()))
                    && events.equals(Arrays.asList("mirror:0", "mirror:2", "resume:2", "mirror:0", "mirror:5")),
                    "a full 200 response replaces the prefix and resets progress");
            rangeStatus = 206;
            rangeBody = new byte[]{3};
            fallback(release, part, true, "a second interruption goes directly to GitHub");
            rangeBody = new byte[]{3, 2, 0};
            fallback(release, part, true, "checksum includes the resumed suffix");
            routes.put(APK, BYTES);
            redirect = APK;
            fallback(release, part, false, "no APK redirects from mirror");
            redirect = null;
            routes.remove(APK);
            fallback(release, part, false, "mirror missing");
            routes.put(APK, new byte[0]);
            fallback(release, part, false, "mirror with no prefix");
            routes.put(APK, Arrays.copyOf(BYTES, 2));
            events.clear();
            AppUpdates.transfer(release, part, progress);
            check(events.equals(Arrays.asList("mirror:0", "mirror:2", "resume:2", "github:0", "github:5")),
                    "restart the count on a new source");

            byte[] large = new byte[4 * 1024 * 1024];
            new java.util.Random(96).nextBytes(large);
            int cut = 3 * 1024 * 1024 + 123;
            routes.put(APK, Arrays.copyOf(large, cut));
            rangeReply = "bytes " + cut + "-" + (large.length - 1) + "/" + large.length;
            rangeBody = Arrays.copyOfRange(large, cut, large.length);
            UpdateRelease bigRelease = UpdateRelease.fromRelay(metadata("0.9.3", large.length, digest(large)), ORIGIN);
            requests.clear();
            ranges.clear();
            List<Long> counts = new java.util.ArrayList<>();
            AppUpdates.transfer(bigRelease, part, (github, received) -> counts.add(received));
            check(requests.equals(Arrays.asList(APK, APK)) && ranges.equals(Collections.singletonList("bytes=" + cut + "-"))
                    && Arrays.equals(large, Files.readAllBytes(part.toPath())), "resume after a non-aligned 3 MiB prefix");
            check(counts.size() <= 102 && counts.get(counts.size() - 1) == large.length
                    && counts.equals(new java.util.ArrayList<>(new java.util.TreeSet<>(counts))),
                    "multi-buffer progress is increasing, throttled and completes once");

            routes.put(APK, new byte[]{1, 2, 3, 4, 5, 6});
            fallback(release, part, false, "mirror too large");
            routes.put(APK, new byte[]{1, 2, 3, 4, 5});
            fallback(release, part, false, "mirror checksum mismatch");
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

    private static void cancelDuringTransfer(UpdateRelease release, File part, boolean resume) throws Exception {
        requests.clear();
        List<String> events = new CopyOnWriteArrayList<>();
        blocked = new CountDownLatch(1);
        blockRange = resume;
        slow = resume ? null : APK;
        AppUpdates.Download download = new AppUpdates.Download(release, (github, count) -> events.add("mirror:" + count));
        Thread worker = new Thread(() -> {
            try { download.transfer(part); }
            catch (IOException cancelled) { events.add("cancelled"); }
            catch (Exception unexpected) { throw new AssertionError(unexpected); }
        });
        worker.start();
        check(blocked.await(2, TimeUnit.SECONDS), "mirror is blocked in network I/O");
        download.cancel();
        if (!resume) worker.interrupt(); // The resumed read must be released by disconnect() alone.
        worker.join(2000);
        slow = null;
        blockRange = false;
        check(!worker.isAlive() && requests.equals(resume ? Arrays.asList(APK, APK) : Collections.singletonList(APK))
                && events.equals(resume ? Arrays.asList("mirror:0", "mirror:2", "cancelled") : Arrays.asList("mirror:0", "cancelled")),
                "cancel during network I/O must not start GitHub or finish");
    }

    private static void fallback(UpdateRelease release, File part, boolean resume, String message) throws Exception {
        requests.clear();
        AppUpdates.transfer(release, part, IGNORE);
        check(requests.equals(resume ? Arrays.asList(APK, APK, PUBLIC) : Arrays.asList(APK, PUBLIC))
                && Arrays.equals(BYTES, Files.readAllBytes(part.toPath())), message);
    }

    private static final class Response extends HttpsURLConnection {
        private final CountDownLatch disconnected = new CountDownLatch(1);
        private boolean ranged;
        Response(URL url) { super(url); }
        public int getResponseCode() throws IOException {
            if (connected) return responseCode;
            String target = url.toString();
            requests.add(target);
            if (getInstanceFollowRedirects() || getUseCaches() || getRequestProperty("Cookie") != null
                    || getRequestProperty("Authorization") != null || url.getUserInfo() != null
                    || (target.startsWith(ORIGIN) && !target.equals(META) && !target.equals(APK))) violations.add(target);
            String range = getRequestProperty("Range");
            if (range != null) {
                ranged = true;
                ranges.add(range);
                ifRange = getRequestProperty("If-Range");
                if (!target.equals(APK) || !"identity".equals(getRequestProperty("Accept-Encoding"))) violations.add(target);
                connected = true;
                return responseCode = rangeStatus;
            }
            if (target.equals(redirect)) return 302;
            if (target.equals(slow)) {
                if (target.equals(APK)) blocked.countDown();
                try { new CountDownLatch(1).await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { throw new IOException("interrupted"); }
                throw new IOException("timeout");
            }
            return routes.containsKey(target) ? 200 : 404;
        }
        public String getHeaderField(String name) {
            if ("Content-Range".equalsIgnoreCase(name)) return rangeReply;
            return routes.containsKey(ASSET) ? ASSET : "https://unknown.example/fake.apk";
        }
        public InputStream getInputStream() {
            if (ranged && blockRange) return new InputStream() {
                public int read() throws IOException {
                    blocked.countDown();
                    try { disconnected.await(10, TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { throw new IOException("interrupted"); }
                    throw new IOException("disconnected");
                }
            };
            if (ranged) return new ByteArrayInputStream(rangeBody);
            if (dropRead && url.toString().equals(APK)) return new InputStream() {
                private int index;
                public int read() throws IOException {
                    if (index == 2) throw new IOException("connection reset");
                    return BYTES[index++];
                }
            };
            return new ByteArrayInputStream(routes.get(url.toString()));
        }
        public void connect() {}
        public void disconnect() { disconnected.countDown(); }
        public boolean usingProxy() { return false; }
        public String getCipherSuite() { return ""; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
    }
}
