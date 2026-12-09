package local.ai.anywhere;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class PaperTranslationTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        requests(); resources(); lateWorker(); pdfHint();
        System.out.println("PaperTranslationTest: " + checks + " checks passed");
    }

    private static void requests() throws Exception {
        PaperTranslation.Ownership state = new PaperTranslation.Ownership();
        PaperTranslation.Session first = state.current;
        PaperTranslation.Request pick = state.request(false);
        require(pick.owner == first && !pick.save && pick.source == null, "pick belongs to initiating workspace");
        reject(() -> state.request(false));
        require(state.take(pick.code + 1) == null && state.pending == pick, "unrelated result cannot consume pending picker");
        require(state.take(pick.code) == pick && state.pending == null, "matching result consumed once");
        require(state.take(pick.code) == null, "duplicate result ignored");
        PaperTranslation.Request cancelled = state.request(false);
        state.cancelRequest();
        require(state.isCurrent(first), "dismissing panel preserves resumable workspace");
        PaperTranslation.Request reopened = state.request(false);
        require(reopened.code != cancelled.code, "reopened picker never reuses late result code");
        require(state.take(cancelled.code) == null && state.pending == reopened, "old cancelled picker cannot affect new pick");
        PaperTranslation.Session removed = state.reset();
        require(removed == first && first.closed && !state.isCurrent(first), "Activity close invalidates old owner");
        require(state.take(reopened.code) == null, "close clears pending SAF ownership");
        PaperTranslation.Ownership recreated = new PaperTranslation.Ownership();
        PaperTranslation.Request fresh = recreated.request(false);
        require(fresh.code != reopened.code, "new Activity has distinct request identity");
        require(recreated.take(reopened.code) == null && recreated.pending == fresh, "old Activity return cannot consume new Activity request");
        require(PaperTranslation.Ownership.ownsCode(pick.code), "owned stale codes safely consumed");
        require(!PaperTranslation.Ownership.ownsCode(0x3400) && !PaperTranslation.Ownership.ownsCode(0x4000), "browser and Tools request ranges unchanged");
        recreated.cancelRequest(); first.dispose(); state.current.dispose(); recreated.current.dispose();
    }

    private static void resources() throws Exception {
        PaperTranslation.Ownership state = new PaperTranslation.Ownership();
        PaperTranslation.Session original = state.current;
        File input = file("original PDF"), translated = file("completed translation");
        original.document = new LocalAgentPdf.Document(input, 4);
        original.output = translated; original.completed = 2;
        PaperTranslation.Request save = state.request(true);
        require(save.source == translated && save.owner == original, "export captures exact source, not mutable current file");
        state.cancelRequest();
        require(input.exists() && translated.exists() && original.completed == 2, "cancelled save retains completed pages");
        PaperTranslation.Request pick = state.request(false); state.take(pick.code);
        File candidate = file("replacement PDF"); original.offer(new LocalAgentPdf.Document(candidate, 3));
        original.dropCandidate();
        require(!candidate.exists() && input.exists() && translated.exists(), "cancelled PDF load deletes candidate only");
        require(original.completed == 2 && original.document.pageCount == 4, "cancelled replacement preserves resumption");
        File replacement = file("accepted PDF"); original.offer(new LocalAgentPdf.Document(replacement, 5)); original.acceptCandidate();
        require(!input.exists() && !translated.exists() && replacement.exists(), "successful replacement releases old resources");
        require(original.completed == 0 && original.output == null && original.document.pageCount == 5, "new document starts empty");
        original.output = file("new completed output"); original.completed = 1;
        PaperTranslation.Request newSave = state.request(true);
        require(newSave.source != save.source && newSave.source == original.output, "new export binds replacement output");
        require(state.take(save.code) == null && state.pending == newSave, "duplicate old save cannot launch new export");
        require(state.take(newSave.code) == newSave && state.take(newSave.code) == null, "new save delivered exactly once");
        original.token = new NativeMediaHttp.Token(); reject(() -> state.request(false)); original.token = null;
        PaperTranslation.Session detached = state.reset(); detached.dispose();
        require(!replacement.exists() && !newSave.source.exists(), "closed idle session releases only its resources");
        File late = file("late opened PDF");
        require(!detached.offer(new LocalAgentPdf.Document(late, 1)) && !late.exists(), "late load after close deletes its own temporary file");
        state.current.dispose();
    }

    private static void lateWorker() throws Exception {
        PaperTranslation.Ownership state = new PaperTranslation.Ownership();
        PaperTranslation.Session old = state.current;
        File oldInput = file("old PDF"), oldOutput = file("old translation");
        old.document = new LocalAgentPdf.Document(oldInput, 2); old.output = oldOutput; old.completed = 1;
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        old.token = new NativeMediaHttp.Token();
        Thread worker = new Thread(() -> {
            started.countDown();
            for (;;) { try { release.await(); return; } catch (InterruptedException expected) { /* Simulate a provider still unwinding. */ } }
        }, "paper-test-held-provider");
        old.token.worker = worker; worker.start();
        require(started.await(5, TimeUnit.SECONDS), "old worker running");
        PaperTranslation.Session detached = state.reset(); Thread cleanup = detached.dispose();
        File newInput = file("new PDF"), newOutput = file("new translation");
        PaperTranslation.Session fresh = state.current;
        fresh.document = new LocalAgentPdf.Document(newInput, 7); fresh.output = newOutput; fresh.completed = 3;
        try {
            require(old.token.isCancelled() && old.closed, "close signals active translation or save cancellation");
            require(cleanup != null && oldInput.exists() && oldOutput.exists(), "source retained until worker releases it");
            require(!state.isCurrent(old) && state.isCurrent(fresh), "late callback cannot mutate reopened workspace");
            release.countDown(); worker.join(5000); cleanup.join(5000);
            require(!worker.isAlive() && !cleanup.isAlive(), "cleanup finishes after old worker");
            require(!oldInput.exists() && !oldOutput.exists(), "old worker cleanup releases old files");
            require(newInput.exists() && newOutput.exists() && fresh.completed == 3, "old cleanup does not delete new PDF/output or reset count");
            require(new String(Files.readAllBytes(newOutput.toPath()), StandardCharsets.UTF_8).equals("new translation"), "new translation bytes remain intact");
        } finally { release.countDown(); worker.join(5000); if (cleanup != null) cleanup.join(5000); fresh.dispose(); }
    }

    private static void pdfHint() {
        AtomicInteger reads = new AtomicInteger();
        require(ResearchBrowserFiles.pdfDownload("https://example.test/PAPER.PDF?download=1#page=2", () -> { reads.incrementAndGet(); throw new SecurityException(); }), "PDF URL hint needs no provider metadata");
        require(reads.get() == 0, "known PDF does not query metadata");
        require(ResearchBrowserFiles.pdfDownload("https://example.test/attachment", () -> "application/pdf"), "mail attachment MIME detects PDF");
        require(!ResearchBrowserFiles.pdfDownload("https://example.test/attachment", () -> { throw new SecurityException(); }), "revoked provider metadata does not crash saved download");
        require(!ResearchBrowserFiles.pdfDownload("https://example.test/attachment", () -> { throw new IllegalStateException(); }), "provider failure only skips optional hint");
        require(!ResearchBrowserFiles.pdfDownload("https://example.test/attachment", () -> null), "missing type safe");
        require(!ResearchBrowserFiles.pdfDownload("https://example.test/attachment", () -> "text/plain"), "ordinary file not offered as PDF");
        require(!ResearchBrowserFiles.pdfDownload(null, () -> { throw new AssertionError(); }), "local text export never queries PDF metadata");
    }
    private static File file(String text) throws Exception { File file = File.createTempFile("paper-owner-test-", ".tmp"); Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8)); return file; }
    private static void reject(Runnable action) { boolean rejected = false; try { action.run(); } catch (IllegalStateException expected) { rejected = true; } require(rejected, "duplicate/busy picker rejected"); }
    private static void require(boolean value, String label) { checks++; if (!value) throw new AssertionError(label); }
}
