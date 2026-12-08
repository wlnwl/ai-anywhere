package local.ai.anywhere;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Persistence boundary: claim a due occurrence before attempting its system notification. */
final class LocalAgentReminderLedger {
    interface Store {
        Map<String, ?> all();
        boolean write(Map<String, String> values, Set<String> remove);
    }
    private final Store store;
    LocalAgentReminderLedger(Store store) { this.store = store; }
    List<LocalAgentReminderPlan> list() {
        List<LocalAgentReminderPlan> entries = new ArrayList<>();
        Map<String,String> migrate = new LinkedHashMap<>();
        for (Map.Entry<String,?> entry : store.all().entrySet()) {
            if (!(entry.getValue() instanceof String)) throw new IllegalStateException("已保存的提醒无法读取，原数据已保留。");
            String raw = (String) entry.getValue();
            LocalAgentReminderPlan plan = LocalAgentReminderPlan.decode(entry.getKey(), raw);
            entries.add(plan);
            if (!raw.startsWith("{")) migrate.put(entry.getKey(), plan.encode());
        }
        // One atomic migration, preserving old IDs and exact one-shot instants / PendingIntent identity.
        if (!migrate.isEmpty()) write(migrate, Collections.emptySet());
        entries.sort(Comparator.comparingLong(entry -> entry.at)); return entries;
    }
    LocalAgentReminderPlan get(String id) { for (LocalAgentReminderPlan entry : list()) if (entry.id.equals(id)) return entry; return null; }
    void save(LocalAgentReminderPlan plan, boolean replace, long now) {
        List<LocalAgentReminderPlan> current = list(); boolean exists = false;
        for (LocalAgentReminderPlan entry : current) if (entry.id.equals(plan.id)) exists = true;
        if (replace && !exists) throw new IllegalArgumentException("指定提醒已结束或移除，请重新选择。");
        if (!replace && exists) throw new IllegalArgumentException("提醒编号已存在。");
        if (!replace && current.size() >= 100) throw new IllegalStateException("待提醒项目已达 100 项。");
        if (plan.at <= now) throw new IllegalArgumentException("请选择未来的时间。");
        write(Collections.singletonMap(plan.id, plan.encode()), Collections.emptySet());
    }
    void replace(LocalAgentReminderPlan plan, LocalAgentReminderPlan expected, long now) {
        LocalAgentReminderPlan current = get(plan.id);
        if (current == null || !current.encode().equals(expected.encode())) throw new IllegalArgumentException("提醒已变化，请重新查看后调整。");
        save(plan, true, now);
    }
    boolean remove(String id) {
        if (get(id) == null) return false;
        write(Collections.emptyMap(), Collections.singleton(id)); return true;
    }
    LocalAgentReminderPlan claim(String id, long now) {
        LocalAgentReminderPlan due = get(id);
        if (due == null || due.at > now) return null;
        LocalAgentReminderPlan next = due.afterDelivery(now);
        if (next == null) write(Collections.emptyMap(), Collections.singleton(id));
        else write(Collections.singletonMap(id, next.encode()), Collections.emptySet());
        return due;
    }
    private void write(Map<String,String> values, Set<String> remove) {
        if (!store.write(values, remove)) throw new IllegalStateException("未能保存提醒，操作未完成。");
    }
}
