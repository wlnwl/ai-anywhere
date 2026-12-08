package local.ai.anywhere;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads the actual packaged text catalog from the assets tree or an APK, then selects each real entry. */
public final class LocalAgentBundledSkillsTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass the assets directory or an APK path");
        Path source = Paths.get(args[0]);
        Path privateDir = Files.createTempDirectory("ai-anywhere-bundled-library-");
        try (AssetSource assets = new AssetSource(source)) {
            List<LocalAgentSkills.Entry> entries = LocalAgentSkills.loadBundled(assets);
            check(entries.size() == 5, "Five real upstream-derived text entries packaged");
            LocalAgentSkills library = new LocalAgentSkills(privateDir.toFile(), entries);
            check(library.list().size() == 5, "All bundled entries visible in the same picker inventory");
            check(library.context(Collections.emptySet()).isEmpty(), "Bundling does not implicitly select any entry");
            for (LocalAgentSkills.Entry entry : entries) {
                check(entry.builtin && entry.id.startsWith("builtin:mika:"), "Read-only origin and distinct ID");
                check(entry.source.contains("6b903941fca6ac5fe11b4deb40a1d5f72e219ea4")
                        && entry.source.contains("SHA-256："), "Full upstream revision and original digest visible in entry provenance");
                String selected = library.context(Collections.singleton(entry.id));
                check(selected.contains(entry.title) && selected.contains("Mika · Apache-2.0"), "Selecting real packaged entry returns its text and attribution");
                check(selected.length() <= LocalAgentSkills.MAX_CONTEXT, "Packaged context bounded");
                check(!entry.body.contains("run_bundled_script") && !entry.body.contains("run_command")
                        && !entry.body.contains("/workspace/") && !entry.body.contains("phone-shell")
                        && !entry.body.contains("web_read_page") && !entry.body.contains("su -c"), "No executable Mika or shell workflow copied");
                denied(() -> library.delete(entry.id), "Bundled entry cannot be deleted as user data");
                denied(() -> library.save(entry.id, entry.kind, entry.title, "", "replace"), "Bundled entry cannot be overwritten");
            }
            check(!Files.exists(privateDir.resolve("local-agent-library")), "Browsing and selecting built-ins writes no private user library");
            LocalAgentSkills.Entry mine = library.save(null, LocalAgentSkills.Kind.SKILL, "我的步骤", "", "用户正文");
            check(library.list().size() == 6 && !mine.builtin, "User entries coexist with bundled entries without becoming built-in");
            check(library.context(new java.util.LinkedHashSet<>(Arrays.asList(mine.id, entries.get(0).id))).contains("用户正文"), "Explicit mixed selection works");
            String license = LocalAgentSkills.bundledLicense(assets);
            check(license.contains("Copyright 2026 wangzan101") && license.contains("Version 2.0, January 2004"), "Readable upstream NOTICE and full Apache license available");
            check(hash(assets, "LICENSE").equals("3DDF9BE5C28FE27DAD143A5DC76EEA25222AD1DD68934A047064E56ED2FA40C5"), "Full upstream license copied byte-for-byte");
            check(hash(assets, "MIKA-NOTICE").equals("77EBB8B72010882DC4C8AEBEB8E49D97F07563F9220359FF8014F047C312B466"), "Original upstream notice preserved byte-for-byte");
            check(hash(assets, "google-calendar.md").equals("B6929E09A1F9E74C660AF25585E3AE2EFBCA5BBE334157857B9D0EC217E2D10B"), "Actual upstream Calendar file copied byte-for-byte");
            check(hash(assets, "transcript-formats.md").equals("60D0C3DA0A82DBFD16453DD9AE83D90BED1BECFB0A067535D3789B59451E4757"), "Actual upstream transcript-format reference copied byte-for-byte");
            System.out.println("LocalAgentBundledSkillsTest passed (" + checks + " checks; " + (assets.zip == null ? "assets" : "APK") + ")");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(privateDir)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static String hash(LocalAgentSkills.Assets assets, String name) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = assets.open("local-agent-knowledge/" + name)) {
            byte[] bytes = new byte[4096]; int count;
            while ((count = input.read(bytes)) != -1) digest.update(bytes, 0, count);
        }
        StringBuilder text = new StringBuilder();
        for (byte value : digest.digest()) text.append(String.format("%02X", value & 255));
        return text.toString();
    }
    private interface Checked { void run() throws Exception; }
    private static void denied(Checked action, String message) throws Exception {
        checks++; try { action.run(); } catch (IllegalArgumentException expected) { return; } throw new AssertionError(message);
    }
    private static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
    private static final class AssetSource implements LocalAgentSkills.Assets, AutoCloseable {
        final Path root;
        final ZipFile zip;
        AssetSource(Path root) throws IOException { this.root = root; zip = Files.isDirectory(root) ? null : new ZipFile(root.toFile()); }
        @Override public InputStream open(String name) throws IOException {
            if (zip == null) return Files.newInputStream(root.resolve(name));
            ZipEntry entry = zip.getEntry("assets/" + name);
            if (entry == null) throw new IOException("Missing packaged asset: " + name);
            return zip.getInputStream(entry);
        }
        @Override public void close() throws IOException { if (zip != null) zip.close(); }
    }
}
