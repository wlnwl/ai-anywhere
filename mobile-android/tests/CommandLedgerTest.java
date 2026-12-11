package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public final class CommandLedgerTest {
    private static int checks;
    private static void check(boolean ok) { if (!ok) throw new AssertionError("command ledger check " + (checks + 1)); checks++; }
    interface Operation { void run() throws Exception; }
    private static void reject(Operation op) throws Exception {
        try { op.run(); throw new AssertionError("expected invalid transfer"); }
        catch (IOException expected) { checks++; }
    }
    static JSONObject stage(String id, int round, String phase, int attempt, String state) throws Exception {
        return new JSONObject().put("id", id).put("roomMessageId", "post").put("roomCourtRun", round)
            .put("roomManaged", new JSONObject().put("attempt", attempt).put("phase", phase))
            .put("status", state).put("title", "三省六部").put("updatedAt", round * 100);
    }
    static JSONObject project(String id, JSONObject... tasks) throws Exception {
        return new JSONObject().put("id", id).put("name", "Team " + id)
            .put("roomMessages", new JSONArray().put(new JSONObject().put("id", "post").put("text", "目标")))
            .put("tasks", new JSONArray(Arrays.asList(tasks)));
    }
    public static void main(String[] args) throws Exception {
        JSONObject old = stage("old",1,"summary",1,"completed").put("result","未通过");
        old.getJSONObject("roomManaged").put("verdict","blocked");
        JSONObject dispatch = stage("dispatch",2,"office",1,"completed").put("roomCourtStage","dispatch");
        JSONObject retained = stage("report",2,"work",1,"completed").put("roomParentTaskId","dispatch")
                .put("publicationArtifacts",new JSONArray().put(new JSONObject().put("name","Proof.APK")));
        JSONObject bad = stage("bad",2,"work",1,"completed").put("roomParentTaskId","dispatch")
                .put("publicationTests",new JSONArray().put(new JSONObject().put("command","npm test").put("exitCode",1)));
        JSONObject work = stage("work",2,"work",2,"completed").put("roomParentTaskId","dispatch")
                .put("publicationTests",new JSONArray().put(new JSONObject().put("command","node --test").put("exitCode",0)))
                .put("worktreePatchHash","a").put("result","改动已提交");
        work.getJSONObject("roomManaged").put("recovery","verify");
        JSONObject summary = stage("summary",2,"summary",2,"completed").put("roomReturnForTaskId","dispatch").put("result","完成");
        summary.getJSONObject("roomManaged").put("verdict","passed").put("retainedWorkIds",new JSONArray().put("report"));
        JSONObject project = project("A",old,dispatch,retained,bad,work,summary);
        JSONObject second = stage("another",1,"work",1,"running")
                .put("approval",new JSONObject().put("decision",JSONObject.NULL));
        JSONObject directory = new JSONObject().put("projects", new JSONArray().put(project).put(project("B",second)));
        List<CommandLedger.Run> runs = CommandLedger.collect(directory);
        check(runs.size()==3);
        CommandLedger.Run latest = runs.get(0);
        check(latest.latest && latest.round==2 && latest.state.equals(CommandLedger.DONE));
        check(latest.outputs.size()==3 && latest.outputs.contains(retained) && !latest.outputs.contains(bad));
        check(latest.matches("proof.apk") && latest.matches("team a") && !latest.matches("team b"));
        check(latest.files==1 && latest.tests==1 && latest.failedTests==0 && latest.patches==1);
        check(latest.report().contains("node --test") && latest.report().contains("Proof.APK"));
        check(!runs.get(1).latest && runs.get(1).state.equals(CommandLedger.BLOCKED));
        check(runs.get(2).latest && runs.get(2).state.equals(CommandLedger.ACTION));
        check(CommandLedger.continuable(latest.steps)==dispatch);
        check(CommandLedger.continuable(Arrays.asList(dispatch,bad))==null);
        check(CommandLedger.verdict(work).equals("仅补验证"));
        summary.put("status","running");
        check(CommandLedger.collect(directory).get(0).state.equals(CommandLedger.RUNNING));
        check(CommandLedger.continuable(latest.steps)==null);
        summary.put("status","failed");
        check(CommandLedger.collect(directory).get(0).state.equals(CommandLedger.BLOCKED));
        check(CommandLedger.continuable(latest.steps)==dispatch);
        summary.getJSONObject("roomManaged").put("reconnectingAt",1000);
        check(CommandLedger.phase(summary).equals("自动恢复中"));
        JSONObject file = new JSONObject().put("projectId","A").put("id","file-1");
        String grant = "/api/room-attachments/A";
        check(DeliveryTransfer.location("https://example.org:8443","A",file,grant).toString().equals("https://example.org:8443/api/room-attachments/A/file-1"));
        reject(() -> DeliveryTransfer.location("http://example.org","A",file,grant));
        reject(() -> DeliveryTransfer.location("https://example.org","A",file,"https://invalid.org/file"));
        reject(() -> DeliveryTransfer.location("https://example.org","B",file,"/api/room-attachments/B"));
        reject(() -> DeliveryTransfer.location("https://example.org","A",file.put("id","../steal"),grant));
        byte[] sample = new byte[]{97,98,99};
        String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DeliveryTransfer.copy(new ByteArrayInputStream(sample),out,3,hash);
        check(Arrays.equals(out.toByteArray(),sample));
        reject(() -> DeliveryTransfer.copy(new ByteArrayInputStream(sample),out,2,hash));
        reject(() -> DeliveryTransfer.copy(new ByteArrayInputStream(sample),out,4,hash));
        reject(() -> DeliveryTransfer.copy(new ByteArrayInputStream(sample),out,3,"invalid"));
        reject(() -> DeliveryTransfer.copy(new ByteArrayInputStream(sample),out,DeliveryTransfer.LIMIT + 1,hash));
        System.out.println("CommandLedgerTest: " + checks + " checks passed");
    }
}
