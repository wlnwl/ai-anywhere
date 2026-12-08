package local.ai.anywhere;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Read-only task inventory plus process-local identities. Nothing in a listing starts or resumes work. */
final class LocalAgentTaskCenter {
    enum State { RUNNING, NEEDS_REVIEW, RESUMABLE, COMPLETE, UNAVAILABLE, ORPHAN, QUEUED }
    private static final Map<String, Map<String, Running>> ACTIVE = new HashMap<>();
    private final LocalAgentCheckpoint checkpoints;
    private final String scope;
    private final LocalAgentQueue queue;

    LocalAgentTaskCenter(LocalAgentCheckpoint checkpoints) {
        this(checkpoints, null);
    }
    LocalAgentTaskCenter(LocalAgentCheckpoint checkpoints, LocalAgentQueue queue) {
        if (checkpoints == null) throw new IllegalArgumentException("需要本机任务存储。");
        this.checkpoints = checkpoints; this.scope = checkpoints.scopeKey(); this.queue = queue;
    }

    static final class Running {
        final String sessionId, runId, userText;
        final long startedAt;
        private final String scope;
        private volatile String status;
        private Running(String scope, String sessionId, String userText, String status) {
            this.scope = scope; this.sessionId = sessionId; this.userText = userText;
            this.runId = UUID.randomUUID().toString(); this.startedAt = System.currentTimeMillis(); this.status = status;
        }
    }

    static final class Entry {
        final String sessionId, title, taskId, runId, status, detail;
        final long updatedAt;
        final int completedTools;
        final int pendingCount, blockedCount;
        final State state;
        private final boolean hasChat, hasCheckpoint;
        private final String scope, version;
        private Entry(String scope, String version, String id, String title, LocalAgentCheckpoint.Snapshot snapshot, String error, Running active, boolean hasChat, LocalAgentQueue.Summary queued) {
            this.scope = scope; this.version = version;
            this.sessionId = id; this.title = title; this.hasChat = hasChat;
            this.hasCheckpoint = snapshot != null || error != null;
            this.taskId = snapshot == null ? "" : snapshot.taskId;
            this.runId = active == null ? "" : active.runId;
            this.updatedAt = Math.max(snapshot != null ? snapshot.updatedAt : active != null ? active.startedAt : 0, queued == null ? 0 : queued.updatedAt);
            this.completedTools = snapshot == null ? 0 : snapshot.completedTools;
            this.pendingCount = queued == null ? 0 : queued.pending; this.blockedCount = queued == null ? 0 : queued.blocked;
            if (active != null) {
                state = State.RUNNING; status = "处理中"; detail = active.status;
            } else if (!hasChat) {
                state = State.ORPHAN; status = "原对话缺失";
                detail = "恢复记录仍在本机，但原对话已不存在。不会新建对话或自动执行；可以明确放弃此记录。";
            } else if (error != null) {
                state = State.UNAVAILABLE; status = "无法读取"; detail = error;
            } else if (snapshot == null && queued != null) {
                state = queued.error != null ? State.UNAVAILABLE : State.QUEUED;
                status = queued.error != null ? "队列无法读取" : queued.blocked > 0 ? "队列需要核对" : "队列等待开始";
                detail = queued.error != null ? queued.error : "待执行 " + queued.pending + " 项。"
                        + (queued.blocked > 0 ? "另有 " + queued.blocked + " 项已开始但尚未确认完成，请先核对；不会重新执行。" : "请打开原对话，在前台手动开始队列。");
            } else if (snapshot.stage.equals("COMPLETE")) {
                state = State.COMPLETE; status = "结果待保存"; detail = snapshot.notice();
            } else if (!snapshot.canResume()) {
                state = State.UNAVAILABLE; status = "需要重新准备"; detail = snapshot.notice();
            } else if (snapshot.stage.equals("TOOL_RUNNING")) {
                state = State.NEEDS_REVIEW; status = "需要核对"; detail = snapshot.notice();
            } else {
                state = State.RESUMABLE; status = "可以继续"; detail = snapshot.notice();
            }
        }
        boolean canOpenChat() { return hasChat; }
        boolean canDiscard() { return state != State.RUNNING && hasCheckpoint && !version.isEmpty(); }
    }

    /** chatTitles contains only existing chat records whose stored id was validated by the UI. */
    List<Entry> list(Map<String, String> chatTitles) throws IOException {
        if (chatTitles == null) throw new IllegalArgumentException("需要本机会话清单。");
        Set<String> ids = new LinkedHashSet<>(checkpoints.sessionIds());
        Map<String, LocalAgentQueue.Summary> queued = new HashMap<>();
        if (queue != null) for (LocalAgentQueue.Summary row : queue.summaries()) { queued.put(row.sessionId, row); ids.add(row.sessionId); }
        synchronized (ACTIVE) {
            Map<String, Running> active = ACTIVE.get(scope);
            if (active != null) ids.addAll(active.keySet());
        }
        List<Entry> entries = new ArrayList<>();
        for (String id : ids) {
            LocalAgentCheckpoint.Snapshot snapshot = null; String error = null, version = "";
            try {
                LocalAgentCheckpoint.Listed record = checkpoints.inspect(id);
                snapshot = record.snapshot; error = record.error; version = record.version;
            }
            catch (IOException unreadable) { error = "这项恢复记录无法解密或读取。其他任务不受影响；没有执行任何操作。"; }
            Running active;
            synchronized (ACTIVE) { active = current(id); }
            // A first-network failure with no tool execution is still an ordinary retryable draft.
            LocalAgentQueue.Summary waiting = queued.get(id);
            if (snapshot == null && error == null && active == null && waiting == null) continue;
            String fallback = snapshot != null ? snapshot.userText : active != null ? active.userText : waiting != null ? waiting.nextText : "无法读取的任务";
            String title = chatTitles.containsKey(id) ? chatTitles.get(id) : fallback;
            title = title == null || title.trim().isEmpty() ? "本机任务" : title.trim();
            if (title.length() > 80) title = title.substring(0, 80) + "…";
            entries.add(new Entry(scope, version, id, title, snapshot, error, active, chatTitles.containsKey(id), waiting));
        }
        entries.sort(Comparator.comparingInt((Entry row) -> row.state == State.RUNNING ? 0 : 1)
                .thenComparing(Comparator.comparingLong((Entry row) -> row.updatedAt).reversed())
                .thenComparing(row -> row.sessionId));
        return Collections.unmodifiableList(entries);
    }

    boolean isRunning(String sessionId) { synchronized (ACTIVE) { return current(sessionId) != null; } }

    Running startSampling(String sessionId, String userText) { return start(sessionId, userText, "正在读取这部手机的实际状态…"); }

    Running start(String sessionId, String userText, String status) {
        if (sessionId == null || !sessionId.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException("本机对话标识无效。");
        synchronized (ACTIVE) {
            if (current(sessionId) != null) throw new IllegalStateException("这项任务仍在执行或停止过程中，请稍后刷新。");
            Running run = new Running(scope, sessionId, userText == null ? "" : userText, status);
            Map<String, Running> active = ACTIVE.get(scope);
            if (active == null) { active = new HashMap<>(); ACTIVE.put(scope, active); }
            active.put(sessionId, run);
            return run;
        }
    }
    void update(Running run, String status) {
        if (run == null) return;
        synchronized (ACTIVE) { if (scope.equals(run.scope) && current(run.sessionId) == run) run.status = status; }
    }
    void finish(Running run) {
        if (run == null) return;
        synchronized (ACTIVE) {
            if (!scope.equals(run.scope) || current(run.sessionId) != run) return;
            Map<String, Running> active = ACTIVE.get(scope); active.remove(run.sessionId);
            if (active.isEmpty()) ACTIVE.remove(scope);
        }
    }

    /** The active check and deletion share a lock with run registration; listing itself never deletes. */
    void discard(String sessionId) throws IOException {
        synchronized (ACTIVE) {
            if (current(sessionId) != null) throw new IOException("任务仍在执行或停止过程中，请稍后刷新再放弃。");
            checkpoints.discard(sessionId);
        }
    }
    void discard(Entry expected) throws IOException {
        if (expected == null || !scope.equals(expected.scope) || !expected.canDiscard()) throw new IOException("请刷新列表后选择可以放弃的任务。");
        synchronized (ACTIVE) {
            if (current(expected.sessionId) != null) throw new IOException("任务仍在执行或停止过程中，请稍后刷新再放弃。");
            checkpoints.discardIfVersion(expected.sessionId, expected.version);
        }
    }
    private Running current(String id) { Map<String, Running> active = ACTIVE.get(scope); return active == null ? null : active.get(id); }
}
