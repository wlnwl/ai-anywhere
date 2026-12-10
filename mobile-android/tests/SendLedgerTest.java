package local.ai.anywhere;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Standalone JVM regressions: no Android runtime, server or real messages involved. */
public final class SendLedgerTest {
    private static int assertions;

    public static void main(String[] args) {
        deliveryLifecycle();
        disconnectIsNotFailure();
        timeoutCanBeResolvedByHistory();
        baselineAndRepeatedText();
        scopesAreIndependent();
        confirmedIsTerminal();
        duplicateIdsDoNotDuplicateMessages();
        newSendOnlyRemovesRejectedDuplicate();
        reconcileUploadedAttachments();
        System.out.println("SendLedgerTest: " + assertions + " assertions passed");
    }

    private static void deliveryLifecycle() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry message = ledger.begin("a", "pc", "chat", " keep spacing \n", Collections.emptyList());
        equal("pending", message.state, "begin appears immediately");
        equal(" keep spacing \n", message.text, "original text is preserved");
        equal(0, message.receiptLevel(), "local submission has no receipt");
        ledger.acknowledge("a");
        equal(1, message.receiptLevel(), "relay acceptance shows one check");
        equal("receipt", message.state, "receipt does not claim accepted");
        ledger.succeed("a");
        equal("accepted", message.state, "success confirms delivery");
        equal(2, message.receiptLevel(), "computer response shows both checks");
        ledger.acknowledge("a");
        equal("accepted", message.state, "late receipt cannot downgrade delivery");
        ledger.fail("a", "late timeout");
        equal("accepted", message.state, "late timeout cannot undo known delivery");
        SendLedger.Entry rejected = ledger.begin("b", "pc", "chat", "denied", null);
        ledger.fail("b", "not allowed");
        equal("failed", rejected.state, "explicit rejection is visible");
        equal("not allowed", rejected.detail, "failure detail remains visible");
        ledger.acknowledge("b");
        equal("failed", rejected.state, "late receipt cannot hide rejection");
    }

    private static void disconnectIsNotFailure() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry pending = ledger.begin("a", "pc", "chat", "one", null);
        SendLedger.Entry received = ledger.begin("b", "pc", "chat", "two", null);
        SendLedger.Entry accepted = ledger.begin("c", "pc", "chat", "three", null);
        SendLedger.Entry other = ledger.begin("d", "other", "chat", "four", null);
        ledger.acknowledge("b");
        ledger.succeed("c");
        ledger.disconnect("pc");
        equal("uncertain", pending.state, "disconnect leaves pending outcome uncertain");
        equal("uncertain", received.state, "receipt is not delivery confirmation");
        equal(1, received.receiptLevel(), "disconnect preserves relay receipt");
        equal(0, pending.receiptLevel(), "disconnect does not invent receipt");
        equal("accepted", accepted.state, "accepted delivery survives disconnect");
        equal("pending", other.state, "other device unaffected");
        ledger.acknowledge("a");
        equal("uncertain", pending.state, "late receipt is not a reconnect");
        ledger.reconcile("pc", "chat", users("new", "one"));
        equal("confirmed", pending.state, "history can resolve uncertain outcome");
        equal(3, ledger.entries("pc", "chat").size(), "disconnect retains all messages");
    }

    private static void baselineAndRepeatedText() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry first = ledger.begin("a", "pc", "chat", "same", Arrays.asList("old"));
        SendLedger.Entry second = ledger.begin("b", "pc", "chat", "same", Arrays.asList("old"));
        ledger.reconcile("pc", "chat", users("old", "same"));
        equal("pending", first.state, "old identical message cannot hide new send");
        equal("pending", second.state, "baseline applies to each send");
        ledger.reconcile("pc", "chat", Arrays.asList(
                new SendLedger.SeenUser("old", "same"),
                new SendLedger.SeenUser("new-one", "same"),
                new SendLedger.SeenUser("new-one", "same")));
        equal("confirmed", first.state, "first fresh row confirms first send");
        equal("pending", second.state, "duplicate remote ID cannot confirm second send");
        ledger.reconcile("pc", "chat", users("new-one", "same"));
        equal("pending", second.state, "reservation survives separate refreshes");
        ledger.reconcile("pc", "chat", users("new-two", "same"));
        equal("confirmed", second.state, "second send requires distinct fresh row");
        SendLedger.Entry noId = ledger.begin("c", "pc", "chat", "empty id", null);
        ledger.reconcile("pc", "chat", users("", "empty id"));
        equal("pending", noId.state, "missing stable ID cannot safely reconcile");
    }

    private static void timeoutCanBeResolvedByHistory() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry message = ledger.begin("a", "pc", "chat", "hello", null);
        ledger.uncertain("a", "result not confirmed");
        equal("uncertain", message.state, "timeout remains uncertain");
        equal("result not confirmed", message.detail, "timeout reason is retained");
        ledger.reconcile("pc", "chat", users("new", "hello"));
        equal("confirmed", message.state, "history can resolve timeout");
        ledger.uncertain("a", "late timeout");
        equal("confirmed", message.state, "late timeout cannot undo history");
        SendLedger.Entry accepted = ledger.begin("b", "pc", "chat", "two", null);
        ledger.succeed("b");
        ledger.uncertain("b", "late timeout");
        equal("accepted", accepted.state, "late timeout cannot undo acceptance");
    }

    private static void scopesAreIndependent() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry device = ledger.begin("a", "pc", "chat", "hello", null);
        ledger.reconcile("other", "chat", users("row", "hello"));
        ledger.reconcile("pc", "different-chat", users("row", "hello"));
        equal("pending", device.state, "other device/chat cannot confirm message");
        equal(0, ledger.entries("pc", "different-chat").size(), "entries filter by chat");
        equal(0, ledger.entries("other", "chat").size(), "entries filter by device");
        SendLedger.Entry other = ledger.begin("b", "other", "chat", "hello", null);
        ledger.reconcile("pc", "chat", users("row", "hello"));
        ledger.reconcile("other", "chat", users("row", "hello"));
        equal("confirmed", device.state, "first scope can use own row");
        equal("confirmed", other.state, "remote IDs are scoped, not global");
    }

    private static void confirmedIsTerminal() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry message = ledger.begin("a", "pc", "chat", "hello", null);
        ledger.reconcile("pc", "chat", users("remote", " hello "));
        equal("confirmed", message.state, "history may arrive before response");
        ledger.acknowledge("a");
        ledger.succeed("a");
        ledger.fail("a", "late error");
        ledger.disconnect("pc");
        equal("confirmed", message.state, "late callbacks cannot downgrade confirmed history");
        equal("", message.detail, "late error does not leak into confirmed presentation");
        ledger.acknowledge("unknown");
        ledger.succeed("unknown");
        ledger.fail("unknown", "irrelevant");
    }

    private static void duplicateIdsDoNotDuplicateMessages() {
        SendLedger ledger = new SendLedger();
        SendLedger.Entry first = ledger.begin("a", "pc", "chat", "hello", null);
        SendLedger.Entry same = ledger.begin("a", "pc", "chat", "hello", null);
        equal(true, first == same, "same request ID is idempotent");
        equal(1, ledger.entries("pc", "chat").size(), "same request does not duplicate bubble");
        boolean rejected = false;
        try { ledger.begin("a", "pc", "chat", "different", null); }
        catch (IllegalArgumentException expected) { rejected = true; }
        equal(true, rejected, "mismatched request ID reuse rejected");
    }

    private static void newSendOnlyRemovesRejectedDuplicate() {
        String reason = "desktop_input_pipe_missing";
        SendLedger ledger = new SendLedger();
        ledger.begin("native", "pc", "chat", "hello", null);
        ledger.uncertain("native", "desktop_delivery_unknown");
        ledger.begin("rejected", "pc", "chat", "hello", null);
        ledger.fail("rejected", reason);
        ledger.begin("edited", "pc", "chat", "edited", null);
        ledger.fail("edited", reason);
        ledger.begin("other", "other", "chat", "hello", null);
        ledger.fail("other", reason);
        ledger.discardRejectedText("pc", "chat", "hello", "");
        equal(2, ledger.entries("pc", "chat").size(), "a new send removes only its explicitly rejected duplicate");
        equal("native", ledger.entries("pc", "chat").get(0).id, "uncertain original stays available for history matching");
        equal("edited", ledger.entries("pc", "chat").get(1).id, "rejected different text stays visible");
        ledger.discardRejected("native");
        ledger.discardRejected("edited");
        equal(1, ledger.entries("pc", "chat").size(), "desktop retry replaces only the exact rejected attachment");
        equal("native", ledger.entries("pc", "chat").get(0).id, "uncertain sends survive explicit desktop retry");
        equal(1, ledger.entries("other", "chat").size(), "another device stays intact");
    }

    private static List<SendLedger.SeenUser> users(String id, String text) {
        return Collections.singletonList(new SendLedger.SeenUser(id, text));
    }

    private static void reconcileUploadedAttachments() {
        SendLedger ledger = new SendLedger();
        String caption = "Please read";
        String first = caption + "\n\n[ticket.txt](<D:/uploads/a-ticket.txt>)";
        String second = caption + "\n\n[ticket.txt](<D:/uploads/b-ticket.txt>)";
        SendLedger.Entry file = ledger.begin("file", "pc", "chat", second, Collections.singleton("old"));
        ledger.succeed("file", "turn-2");
        equal(false, ledger.reconcile("pc", "chat", users("one", first)), "same name in another upload is insufficient");
        equal(false, ledger.reconcile("pc", "chat", users("old", second)), "old row is never consumed");
        equal(true, ledger.reconcile("pc", "chat", users("two", second)), "unique file link confirms and requests redraw");
        equal(false, ledger.reconcile("pc", "chat", users("two", second)), "repeated poll does not redraw or duplicate");
        equal("confirmed", file.state, "file clears after history catches up");

        SendLedger.Entry photo = ledger.begin("photo", "pc", "chat", caption, "/b/image.png", null);
        SendLedger.SeenUser other = new SendLedger.SeenUser("a", caption, "/a/image.png", "turn-3");
        SendLedger.SeenUser stripped = new SendLedger.SeenUser("b", caption, "", "turn-3");
        equal(false, ledger.reconcile("pc", "chat", Arrays.asList(other, stripped)), "caption cannot identify an image");
        ledger.started("photo", "other", "chat", "turn-3");
        ledger.started("photo", "pc", "other", "turn-3");
        equal("pending", photo.state, "other devices and sessions cannot bind a turn");
        ledger.started("photo", "pc", "chat", "turn-3");
        ledger.succeed("photo");
        equal(false, ledger.reconcile("pc", "chat", Collections.singletonList(other)), "conflicting paths in same turn do not match");
        equal(false, ledger.reconcile("pc", "chat", Collections.singletonList(
                new SendLedger.SeenUser("c", caption, "", "turn-4"))), "another turn cannot stand in for a stripped image");
        equal(true, ledger.reconcile("pc", "chat", Collections.singletonList(stripped)), "receipt binds a stripped image to its own turn");
        equal("confirmed", photo.state, "receipt and history confirm without resubmitting");
        equal(true, ledger.isConfirmed("photo", "pc", "chat"), "lost success response can release this exact local attachment draft");
        equal(false, ledger.isConfirmed("photo", "pc", "other"), "another chat cannot release the draft");
        SendLedger.Entry legacy = ledger.begin("legacy", "pc", "chat", caption, "/b/image.png", null);
        equal(true, ledger.reconcile("pc", "chat", Collections.singletonList(
                new SendLedger.SeenUser("d", caption, "/b/image.png", ""))), "legacy path works without a turn receipt");
        equal("confirmed", legacy.state, "image reference settled");
    }

    private static void equal(Object expected, Object actual, String reason) {
        assertions++;
        if (!expected.equals(actual)) throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
    }
}
