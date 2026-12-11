package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Project one server snapshot into phone rows. A court round counts once, not once per office. */
final class CommandLedger {
    static final String RUNNING = "进行中", ACTION = "待处理", BLOCKED = "受阻", DONE = "已完成";

    static List<JSONObject> rows(JSONObject object, String name) {
        JSONArray list = object.optJSONArray(name);
        if (list == null) return Collections.emptyList();
        List<JSONObject> result = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null) result.add(item);
        }
        return result;
    }

    static String phase(JSONObject task) {
        JSONObject mode = task.optJSONObject("roomManaged");
        String stage = task.optString("roomCourtStage");
        if (mode != null) {
            if (mode.has("reconnectingAt")) return "自动恢复中";
            switch (mode.optString("phase")) {
                case "work": return mode.optInt("attempt", 1) == 1 ? "执行" : "返工 " + (mode.optInt("attempt") - 1);
                case "acceptance": return "独立验收";
                case "summary": return "总指挥汇总";
            }
        }
        switch (stage) {
            case "draft": return task.optBoolean("roomCourtRevision") ? "修订" : "拟案";
            case "review": return task.optBoolean("roomCourtRevision") ? "复审" : "复核";
            case "dispatch": return "派工";
        }
        return "";
    }

    static String verdict(JSONObject task) {
        JSONObject m = task.optJSONObject("roomManaged");
        if (m == null) return "";
        String outcome;
        switch (m.optString("verdict")) {
            case "rework": outcome = "退回返工"; break;
            case "blocked": outcome = "未通过"; break;
            case "passed": outcome = "验收通过"; break;
            default: outcome = "";
        }
        String action;
        switch (m.optString("recovery")) {
            case "verify": action = "仅补验证"; break;
            case "repair": action = "修复问题"; break;
            case "retry": action = "重试"; break;
            case "manual": action = "需人工处理"; break;
            default: action = "";
        }
        return action.isEmpty() ? outcome : outcome.isEmpty() ? action : outcome + " · " + action;
    }

    static boolean requiresAction(JSONObject t) {
        JSONObject approval = t.optJSONObject("approval");
        if (approval != null && approval.isNull("decision")) return true;
        JSONObject gate = t.optJSONObject("decisionGate");
        if (gate != null && !gate.has("releasedAt")) return true;
        for (JSONObject event : rows(t, "workerEvents")) if (!event.has("repliedAt")) return true;
        return false;
    }

    // Mirrors courtContinuation on the server. The relay revalidates the expected dispatch id.
    static JSONObject continuable(List<JSONObject> thread) {
        if (thread == null) return null;
        JSONObject dispatch = null;
        for (JSONObject task : thread) {
            if (active(task)) return null;
            if ("dispatch".equals(task.optString("roomCourtStage"))) dispatch = task;
        }
        if (dispatch == null || !("completed".equals(dispatch.optString("status")) ||
                "failed".equals(dispatch.optString("status")))) return null;
        boolean workers = false, resolved = false;
        String id = dispatch.optString("id");
        if (id.isEmpty()) return null;
        for (JSONObject task : thread) {
            if (id.equals(task.optString("roomParentTaskId"))) workers = true;
            if (!id.equals(task.optString("roomReturnForTaskId")) || !task.optString("roomParentTaskId").isEmpty()) continue;
            JSONObject mode = task.optJSONObject("roomManaged");
            resolved = "completed".equals(task.optString("status")) || (mode != null &&
                    "summary".equals(mode.optString("phase")) && "failed".equals(task.optString("status")));
        }
        return workers && !resolved ? null : dispatch;
    }

    static boolean active(JSONObject t) {
        return "running".equals(t.optString("status")) || "queued".equals(t.optString("status"));
    }

    static final class Run {
        final JSONObject project, post;
        final String title;
        final List<JSONObject> steps = new ArrayList<>();
        final List<JSONObject> outputs = new ArrayList<>();
        final int round;
        boolean latest = true;
        long at;
        String state, detail = "", reason = "";
        int tests, failedTests, files, patches;

        Run(JSONObject project, JSONObject post, JSONObject t) {
            this.project = project;
            this.post = post;
            round = t.optInt("roomCourtRun", 1);
            title = post == null ? t.optString("title", "协作任务") : post.optString("text", "项目原帖");
        }

        void resolve() {
            int attempt = 1;
            Set<String> retained = new HashSet<>();
            JSONObject summary = null, current = null;
            boolean pending = false, stopped = false, attention = false, managed = false;
            for (JSONObject task : steps) {
                at = Math.max(at, task.optLong("updatedAt", task.optLong("createdAt")));
                JSONObject m = task.optJSONObject("roomManaged");
                if (m == null) continue;
                managed = true;
                attempt = Math.max(attempt, m.optInt("attempt"));
                if ("summary".equals(m.optString("phase"))) summary = task;
            }
            for (JSONObject task : steps) {
                JSONObject m = task.optJSONObject("roomManaged");
                if (m == null || m.optInt("attempt", 1) != attempt) continue;
                JSONArray kept = m.optJSONArray("retainedWorkIds");
                if (kept != null) for (int i = 0; i < kept.length(); i++) retained.add(kept.optString(i));
            }
            for (JSONObject task : steps) {
                JSONObject m = task.optJSONObject("roomManaged");
                if (m != null && "work".equals(m.optString("phase")) &&
                        m.optInt("attempt", 1) < attempt && !retained.contains(task.optString("id"))) continue;
                if (active(task)) {
                    pending = true;
                    if (current == null || "running".equals(task.optString("status"))) current = task;
                    attention |= requiresAction(task);
                }
                if (!"completed".equals(task.optString("status"))) stopped = true;
                if (m != null && !m.optString("reason").isEmpty()) reason = m.optString("reason");
                int before = tests + files + patches;
                for (JSONObject check : rows(task, "publicationTests")) {
                    tests++;
                    if (check.optInt("exitCode", -1) != 0) failedTests++;
                }
                files += rows(task, "publicationArtifacts").size();
                if (!task.optString("worktreePatchHash").isEmpty()) patches++;
                if (tests + files + patches != before || task.has("artifactIssue") || task.has("deliveryReceipt") ||
                        (!task.optString("result").isEmpty() && "completed".equals(task.optString("status")) &&
                         (task == summary || task.has("worktree") || post == null))) outputs.add(task);
            }
            if (managed) stopped = summary == null || !"completed".equals(summary.optString("status")) ||
                    !"passed".equals(summary.optJSONObject("roomManaged").optString("verdict"));
            state = attention ? ACTION : pending ? RUNNING : stopped ? BLOCKED : DONE;
            if (current != null) {
                detail = current.optString("roomAgentName", current.optString("targetDeviceId", ""));
                String role = phase(current), action = verdict(current);
                if (!role.isEmpty()) detail += " · " + role;
                if (!action.isEmpty()) detail += " · " + action;
                if ("queued".equals(current.optString("status"))) detail += " · 排队中";
            } else if (managed) detail = stopped ? "托管未通过" : "总指挥已汇总 · 验收通过";
            if (managed && !pending && !stopped) reason = "";
        }

        boolean matches(String query) {
            if (query.isEmpty() || title.toLowerCase(Locale.ROOT).contains(query) ||
                    project.optString("name").toLowerCase(Locale.ROOT).contains(query)) return true;
            for (JSONObject task : steps) {
                if (task.optString("roomAgentName").toLowerCase(Locale.ROOT).contains(query) ||
                        task.optString("title").toLowerCase(Locale.ROOT).contains(query)) return true;
                for (JSONObject file : rows(task, "publicationArtifacts"))
                    if (file.optString("name").toLowerCase(Locale.ROOT).contains(query)) return true;
            }
            return false;
        }

        String report() {
            StringBuilder text = new StringBuilder("# ").append(project.optString("name")).append(" · ").append(state)
                    .append("\n\n").append(title).append('\n');
            if (post != null) text.append("\n原帖 ").append(post.optString("id")).append(" · 第 ").append(round).append(" 轮\n");
            for (JSONObject task : steps) {
                text.append("\n## ").append(phase(task)).append(" ").append(task.optString("roomAgentName", task.optString("title")))
                    .append(" · ").append(task.optString("status")).append(" ").append(verdict(task)).append("\n\n")
                    .append(task.optString("result")).append("\n");
                JSONObject tree = task.optJSONObject("worktree");
                if (tree != null) text.append("\n工作树 ").append(tree.optString("path")).append("\n基线 ").append(tree.optString("base")).append('\n');
                if (task.has("worktreePatchHash")) text.append("\n补丁 SHA-256 ").append(task.optString("worktreePatchHash")).append('\n');
                for (JSONObject check : rows(task, "publicationTests")) text.append("\n- ").append(check.optString("command"))
                        .append(" · 退出码 ").append(check.optInt("exitCode", -1)).append('\n');
                for (JSONObject file : rows(task, "publicationArtifacts")) text.append("\n- ").append(file.optString("name"))
                        .append(" · SHA-256 ").append(file.optString("sha256")).append('\n');
                if (task.has("artifactIssue")) text.append("\n成果未上传 ").append(task.optString("artifactIssue")).append('\n');
            }
            return text.toString();
        }
    }

    static List<Run> collect(JSONObject directory) {
        List<Run> result = new ArrayList<>();
        for (JSONObject project : rows(directory, "projects")) {
            Map<String, JSONObject> posts = new HashMap<>();
            for (JSONObject post : rows(project, "roomMessages")) posts.put(post.optString("id"), post);
            Map<String, Run> grouped = new LinkedHashMap<>();
            Map<String, Integer> rounds = new HashMap<>();
            for (JSONObject task : rows(project, "tasks")) {
                String root = task.optString("roomMessageId");
                int round = task.optInt("roomCourtRun", 1);
                String key = root.isEmpty() ? "task:" + task.optString("id") : "room:" + root + ":" + round;
                Run run = grouped.get(key);
                if (run == null) {
                    run = new Run(project, posts.get(root), task);
                    grouped.put(key, run);
                }
                run.steps.add(task);
                if (!root.isEmpty()) rounds.put(root, Math.max(rounds.getOrDefault(root, 1), round));
            }
            for (Run run : grouped.values()) {
                if (run.post != null) run.latest = run.round == rounds.getOrDefault(run.post.optString("id"), 1);
                run.resolve();
                result.add(run);
            }
        }
        result.sort((a, b) -> Long.compare(b.at, a.at));
        return result;
    }
}
