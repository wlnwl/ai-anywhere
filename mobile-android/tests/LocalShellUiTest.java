package local.ai.anywhere;

/** Pure Java checks for the Root-loss boundary and authenticated-scope preference separation. */
public final class LocalShellUiTest {
    private static int checks;

    public static void main(String[] args) {
        check(denied(126, "Root access denied\n"), "exact LocalShell root guard identifies denied authorization");
        check(denied(1, "su: Permission denied\n"), "su refusal identified");
        check(denied(1, "Permission denied\n"), "plain su refusal identified");
        check(denied(126, "su: access denied"), "su access refusal identified");
        for (int exit : new int[] {0, 1, 2, 126, 127, 255}) {
            check(!denied(exit, ""), "exit code alone is not loss of Root: " + exit);
            check(!denied(exit, "cat: /some/file: Permission denied"), "command-level denial is not su revocation: " + exit);
        }
        check(!denied(0, "Root access denied"), "successful user output cannot clear Root");
        check(!denied(1, "Root access denied"), "guard needs its specific failure status");
        check(!denied(1, "ordinary output\nsu: permission denied"), "embedded text cannot clear Root selection");
        check(!denied(2, "permission denied"), "arbitrary failing program status not treated as su refusal");
        check(!LocalShellUi.rootDenied(new LocalShell.Result(LocalShell.Status.EXITED, 126, "Root access denied", true)), "truncated output is not an explicit denial");
        for (LocalShell.Status status : new LocalShell.Status[] {LocalShell.Status.START_FAILED, LocalShell.Status.CANCELLED, LocalShell.Status.TIMED_OUT}) {
            check(!LocalShellUi.rootDenied(new LocalShell.Result(status, -1, "", false)), "temporary execution failure preserves selected setting: " + status);
        }

        String selected = "[\"https://server-a\",\"alice\",\"computer-1\"]";
        String key = LocalShellUi.remotePreferenceKey(selected);
        check(key.equals("phoneShellRemote:" + selected), "key retains exact authenticated JSON scope");
        for (String scope : new String[] {
                "[\"https://server-b\",\"alice\",\"computer-1\"]",
                "[\"https://server-a\",\"bob\",\"computer-1\"]",
                "[\"https://server-a\",\"alice\",\"computer-2\"]",
                "[\"https://server-a\",\"alice:computer-1\",\"\"]"}) {
            check(!key.equals(LocalShellUi.remotePreferenceKey(scope)), "other server/account/computer cannot inherit selected preference");
        }
        check(!key.equals("rememberDiagnosticRoot") && !key.equals("phoneShellRoot"), "manual remote permission separate from diagnostic and Root settings");
        System.out.println("LocalShellUiTest passed (" + checks + " checks)");
    }

    private static boolean denied(int exit, String output) {
        return LocalShellUi.rootDenied(new LocalShell.Result(LocalShell.Status.EXITED, exit, output, false));
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
