package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.File;
import java.nio.file.Files;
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

    private static void managedPost() throws Exception {
        JSONObject post = new JSONObject().put("id", "post").put("text", "编译并交付测试包");
        JSONObject old = stage("old", 1, "summary", 1, "completed");
        old.getJSONObject("roomManaged").put("verdict", "passed");
        JSONObject draft = stage("draft", 2, "office", 1, "queued").put("roomCourtStage", "draft").put("createdAt", 10_000);
        JSONObject review = stage("review", 2, "office", 1, "queued").put("roomCourtStage", "review");
        JSONObject dispatch = stage("dispatch", 2, "office", 1, "queued").put("roomCourtStage", "dispatch");
        JSONObject project = project("demo", old, draft, review, dispatch);
        List<JSONObject> thread = CommandLedger.rows(project, "tasks");
        CommandLedger.Run next = CommandLedger.roomRun(project, post, thread, 0);
        check(next.stage == 1 && next.detail.contains("拟案") && !next.canDeliver());
        check(next.progressAt == 0 && next.elapsed(80_000).equals("1 分钟"));
        check(!CommandLedger.roomRun(project, post, thread, 1).canDeliver());
        check(CommandLedger.roomRun(project, post, thread, 3) == null);
        check(CommandLedger.roomRun(project, post, Arrays.asList(new JSONObject()), 0) == null);
        draft.put("status", "completed").put("updatedAt", 11_000);
        check(CommandLedger.roomRun(project, post, thread, 0).stage == 2);
        review.put("status", "completed").put("updatedAt", 12_000);
        check(CommandLedger.roomRun(project, post, thread, 0).stage == 3);
        dispatch.put("status", "completed").put("updatedAt", 13_000);
        JSONObject accepted = stage("kept", 2, "work", 1, "completed").put("updatedAt", 14_000)
                .put("result", "检查通过").put("publicationArtifacts", new JSONArray().put(new JSONObject().put("name", "checks.txt")));
        JSONObject dropped = stage("old-worker", 2, "work", 1, "completed").put("updatedAt", 59_000)
                .put("result", "旧回执").put("publicationArtifacts", new JSONArray().put(new JSONObject().put("name", "old.apk")));
        JSONObject build = stage("new-worker", 2, "work", 2, "running").put("updatedAt", 99_000)
                .put("roomAgentName", "工部").put("roomProgress", new JSONObject().put("events",
                        new JSONArray().put(new JSONObject().put("kind", "tool").put("at", 15_000))));
        JSONObject pulse = new JSONObject().put("stage", "build").put("progressAt", 16_000).put("heartbeatAt", 97_000);
        JSONObject mode = build.getJSONObject("roomManaged").put("activity", pulse);
        JSONObject check = stage("acceptance", 2, "acceptance", 2, "queued");
        JSONObject summary = stage("summary", 2, "summary", 2, "queued").put("roomAgentName", "尚书省");
        summary.getJSONObject("roomManaged").put("retainedWorkIds", new JSONArray().put("kept"));
        thread.addAll(Arrays.asList(accepted, dropped, build, check, summary));
        CommandLedger.Run live = CommandLedger.roomRun(project, post, thread, 0);
        check(live.progress().equals("阶段 4/6 · 已回报 1/2 · 待回报 1"));
        check(live.detail.contains("正在编译") && live.detail.contains("返工"));
        check(live.progressAt == 16_000 && live.elapsed(100_000).equals("1 分钟"));
        check(!live.canDeliver() && live.outputs.contains(accepted) && !live.outputs.contains(dropped));
        pulse.put("heartbeatAt", 110_000);
        check(CommandLedger.roomRun(project, post, thread, 0).progressAt == 16_000);
        mode.remove("activity");
        check(CommandLedger.roomRun(project, post, thread, 0).progressAt == 15_000);
        build.put("approval", new JSONObject().put("decision", JSONObject.NULL));
        check(CommandLedger.roomRun(project, post, thread, 0).detail.contains("等待工具审批"));
        build.remove("approval");
        mode.put("reconnectingAt", 20_000);
        check(CommandLedger.roomRun(project, post, thread, 0).detail.contains("核对执行结果"));
        mode.remove("reconnectingAt");
        mode.put("queueIssue", "capacity");
        check(CommandLedger.roomRun(project, post, thread, 0).detail.contains("等待并行名额"));
        mode.remove("queueIssue");
        build.put("status", "failed").put("result", "collab_managed_read_stalled");
        check(CommandLedger.roomRun(project, post, thread, 0).progress().contains("缺回执 1"));
        check(CommandLedger.resultText(build).contains("只读任务"));
        build.put("result", "collab_managed_stop_unconfirmed");
        check(CommandLedger.resultText(build).contains("执行现场"));
        build.put("status", "completed").put("result", "Task finished without a final message.");
        check(CommandLedger.roomRun(project, post, thread, 0).progress().contains("缺回执 1"));
        build.put("result", "完成").put("publicationArtifacts", new JSONArray().put(new JSONObject().put("name", "new.apk")))
                .put("worktreePatchHash", "abc");
        CommandLedger.Run inspecting = CommandLedger.roomRun(project, post, thread, 0);
        check(inspecting.stage == 5 && inspecting.progress().contains("已回报 2/2") && !inspecting.canDeliver());
        check.put("status", "completed");
        summary.getJSONObject("roomManaged").put("verdict", "passed");
        check(!CommandLedger.roomRun(project, post, thread, 0).canDeliver());
        summary.put("status", "completed").put("updatedAt", 130_000).put("result", "已验收");
        summary.getJSONObject("roomManaged").put("systemSummaryCause", "no_final_reply");
        CommandLedger.Run done = CommandLedger.roomRun(project, post, thread, 0);
        check(done.stage == 6 && done.canDeliver() && done.latest && done.files == 2 && done.patches == 1);
        String delivery = done.report(true);
        check(done.detail.contains("系统汇总") && !delivery.contains("尚书省") && !delivery.contains("no_final_reply"));
        check(delivery.contains("new.apk") && delivery.contains("checks.txt") && !delivery.contains("old.apk"));
        check(done.report(false).contains("old.apk") && !delivery.contains("旧回执"));
        check(done.elapsed(500_000).equals("2 分钟") && done.progressAt == 130_000);
        check(done.matches("new.apk") && !done.matches("old.apk"));
        summary.getJSONObject("roomManaged").put("verdict", "blocked");
        check(!CommandLedger.roomRun(project, post, thread, 0).canDeliver());
    }
    public static void main(String[] args) throws Exception {
        managedPost();
        JSONObject failedReply = new JSONObject().put("status", "failed");
        JSONObject dispatchTurn = stage("q", 2, "work", 1, "running");
        dispatchTurn.getJSONObject("roomManaged").put("reconnectingAt", 50);
        check(CommandLedger.roomPhase(Arrays.asList(failedReply)).contains("需要处理"));
        check(CommandLedger.roomPhase(Arrays.asList(failedReply, dispatchTurn)).contains("核对"));
        JSONObject latestSummary = stage("s", 3, "summary", 2, "completed");
        latestSummary.getJSONObject("roomManaged").put("verdict", "blocked");
        check(CommandLedger.roomPhase(Arrays.asList(dispatchTurn, latestSummary)).contains("需要处理"));
        latestSummary.getJSONObject("roomManaged").put("verdict", "passed");
        check("已完成".equals(CommandLedger.roomPhase(Arrays.asList(dispatchTurn, latestSummary))));
        check("已完成".equals(CommandLedger.roomPhase(Arrays.asList(failedReply.put("status","completed").put("result","verified")))));
        JSONObject proposed = new JSONObject().put("id","manual").put("goal","待确认计划")
                .put("manual",true).put("status","proposed").put("createdAt",300);
        JSONObject plan = project("Planning").put("publications",new JSONArray().put(proposed));
        JSONObject plans = new JSONObject().put("projects",new JSONArray().put(plan));
        List<CommandLedger.Run> pending = CommandLedger.collect(plans);
        check(pending.size()==1 && pending.get(0).state.equals(CommandLedger.ACTION)
                && pending.get(0).title.equals("待确认计划") && pending.get(0).outputs.isEmpty());
        JSONObject child = new JSONObject().put("id","planner").put("publicationId","manual").put("status","completed");
        plan.getJSONArray("tasks").put(child);
        check(CommandLedger.collect(plans).size()==1 && CommandLedger.collect(plans).get(0).state.equals(CommandLedger.ACTION));
        child.put("status","running");
        proposed.put("status","executing");
        check(CommandLedger.collect(plans).size()==1 && CommandLedger.collect(plans).get(0).state.equals(CommandLedger.RUNNING));
        child.put("publicationRole","work").put("publicationRound",1).put("status","failed")
                .put("publicationArtifacts",new JSONArray().put(new JSONObject().put("name","old.apk")));
        proposed.put("round",2);
        plan.getJSONArray("tasks").put(new JSONObject().put("id","replacement").put("publicationId","manual").put("publicationRole","work")
                .put("publicationRound",2).put("status","running"));
        CommandLedger.Run queued = CommandLedger.collect(plans).get(0);
        check(queued.files==0 && queued.replaced.contains(child) && queued.state.equals(CommandLedger.RUNNING));
        JSONObject old = stage("old",1,"summary",1,"completed").put("result","未通过");
        old.getJSONObject("roomManaged").put("verdict","blocked");
        JSONObject dispatch = stage("dispatch",2,"office",1,"completed").put("roomCourtStage","dispatch");
        JSONObject retained = stage("report",2,"work",1,"completed").put("roomParentTaskId","dispatch")
                .put("publicationArtifacts",new JSONArray().put(new JSONObject().put("name","Proof.APK")));
        JSONObject bad = stage("bad",2,"work",1,"completed").put("roomParentTaskId","dispatch")
                .put("publicationTests",new JSONArray().put(new JSONObject().put("command","npm test").put("exitCode",1)));
        bad.put("publicationArtifacts", new JSONArray().put(new JSONObject().put("name","Proof.APK")));
        JSONObject work = stage("work",2,"work",2,"completed").put("roomParentTaskId","dispatch")
                .put("publicationTests",new JSONArray().put(new JSONObject().put("command","node --test").put("exitCode",0)))
                .put("worktreePatchHash","a").put("result","改动已提交");
        work.getJSONObject("roomManaged").put("recovery","verify");
        JSONObject summary = stage("summary",2,"summary",2,"completed").put("roomReturnForTaskId","dispatch").put("result","完成");
        summary.getJSONObject("roomManaged").put("verdict","passed").put("retainedWorkIds",new JSONArray().put("report"));
        summary.getJSONObject("roomManaged").put("checklist",new JSONArray().put(new JSONObject()
                .put("label","交付 APK").put("status","passed").put("evidence","Proof.APK")));
        JSONObject project = project("A",old,dispatch,retained,bad,work,summary);
        JSONObject second = stage("another",1,"work",1,"running")
                .put("approval",new JSONObject().put("decision",JSONObject.NULL));
        JSONObject directory = new JSONObject().put("projects", new JSONArray().put(project).put(project("B",second)));
        List<CommandLedger.Run> runs = CommandLedger.collect(directory);
        check(runs.size()==3);
        CommandLedger.Run latest = runs.get(0);
        check(latest.latestAccepted && latest.latest && latest.round==2 && latest.state.equals(CommandLedger.DONE));
        check(latest.outputs.size()==3 && latest.outputs.contains(retained) && !latest.outputs.contains(bad));
        check(latest.matches("proof.apk") && latest.matches("team a") && !latest.matches("team b"));
        check(latest.report(false).contains("已替换"));
        check(latest.replaced.contains(bad) && latest.retained.contains("report"));
        check(latest.checklist.size() == 1 && latest.report(false).contains("交付 APK"));
        check(latest.files==1 && latest.tests==1 && latest.failedTests==0 && latest.patches==1);
        check(latest.report(false).contains("node --test") && latest.report(false).contains("Proof.APK"));
        check(!runs.get(1).latest && runs.get(1).state.equals(CommandLedger.BLOCKED));
        check(runs.get(2).latest && runs.get(2).state.equals(CommandLedger.ACTION));
        check(CommandLedger.continuable(latest.steps)==dispatch);
        check(CommandLedger.continuable(Arrays.asList(dispatch,bad))==null);
        check(CommandLedger.verdict(work).equals("仅补验证"));
        JSONObject handoff = stage("transfer",2,"work",2,"completed").put("worktreePatchHash","a");
        work.getJSONObject("roomManaged").put("priorWorkId","transfer");
        JSONObject verified = project("C",dispatch,handoff,work,summary);
        CommandLedger.Run transferRun = CommandLedger.collect(new JSONObject()
                .put("projects",new JSONArray().put(verified))).get(0);
        check(transferRun.replaced.contains(handoff) && transferRun.patches == 1 && transferRun.tests == 1);
        check(CommandLedger.phase(work).equals("补证"));
        old.getJSONObject("roomManaged").put("verdict","passed");
        check(!CommandLedger.collect(directory).get(1).latestAccepted);
        summary.put("status","running");
        check(CommandLedger.collect(directory).get(1).latestAccepted);
        check(CommandLedger.collect(directory).get(0).state.equals(CommandLedger.RUNNING));
        check(CommandLedger.continuable(latest.steps)==null);
        summary.put("status","failed");
        check(CommandLedger.collect(directory).get(0).state.equals(CommandLedger.BLOCKED));
        check(CommandLedger.continuable(latest.steps)==dispatch);
        summary.getJSONObject("roomManaged").put("reconnectingAt",1000);
        check(CommandLedger.phase(summary).equals("自动恢复中"));
        JSONObject build = stage("b", 1, "work", 2, "running");
        JSONObject lastProgress = new JSONObject().put("stage", "build");
        build.getJSONObject("roomManaged").put("activity", lastProgress).put("reworkLimit",3);
        check(CommandLedger.phase(build).equals("返工 1/3"));
        check(CommandLedger.activity(build).equals("正在编译") && !CommandLedger.requiresAction(build));
        lastProgress.put("warning","stalled");
        check(CommandLedger.activity(build).contains("没有新进展") && CommandLedger.requiresAction(build));
        build.put("status","failed");
        check(CommandLedger.activity(build).isEmpty() && !CommandLedger.requiresAction(build));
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
        // User requested transfers survive a cut stream and a fresh one-time grant.
        File cache = Files.createTempDirectory("delivery-test").toFile();
        JSONObject meta = new JSONObject().put("id","build123").put("sha256",hash).put("name","../../evil");
        File partial = DeliveryTransfer.partial(cache, "https://example.org","account","A",meta);
        check(partial.getParentFile().equals(cache));
        check(!partial.equals(DeliveryTransfer.partial(cache,"https://example.org","other","A",meta)));
        check(!partial.equals(DeliveryTransfer.partial(cache,"https://example.org","account","B",meta)));
        try {
            reject(() -> DeliveryTransfer.receive(new ByteArrayInputStream(new byte[]{97,98}),partial,200,null,0,3,hash));
            check(partial.length()==2);
            DeliveryTransfer.receive(new ByteArrayInputStream(new byte[]{99}),partial,206,"bytes 2-2/3",2,3,hash);
            check(Arrays.equals(Files.readAllBytes(partial.toPath()),sample));
            Files.write(partial.toPath(),new byte[]{97});
            DeliveryTransfer.receive(new ByteArrayInputStream(sample),partial,200,null,1,3,hash);
            check(partial.length()==3);
            Files.write(partial.toPath(),new byte[]{98});
            reject(() -> DeliveryTransfer.receive(new ByteArrayInputStream(new byte[]{98,99}),partial,206,"bytes 1-2/3",1,3,hash));
            check(!partial.exists());
            Files.write(partial.toPath(),new byte[]{97});
            reject(() -> DeliveryTransfer.receive(new ByteArrayInputStream(new byte[]{98,99}),partial,206,"bytes 0-1/3",1,3,hash));
            check(!partial.exists());
            reject(() -> DeliveryTransfer.receive(new ByteArrayInputStream(sample),partial,403,null,0,3,hash));
        } finally { partial.delete(); cache.delete(); }
        System.out.println("CommandLedgerTest: " + checks + " checks passed");
    }
}
