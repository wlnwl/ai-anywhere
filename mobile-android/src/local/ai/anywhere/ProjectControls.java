package local.ai.anywhere;

import android.text.InputFilter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static local.ai.anywhere.CommandLedger.rows;

/** Team preferences are refreshed from the relay, never from a device's local agent memory. */
final class ProjectControls {
    private final MainActivity app;
    private final Runnable refresh;
    private DialogUi.Sheet sheet;
    private String account = "", origin = "", pending = "", projectId = "";
    private JSONObject directory;
    private boolean owner;

    ProjectControls(MainActivity app, Runnable refresh) {
        this.app = app;
        this.refresh = refresh;
    }

    void close() {
        if (sheet != null) sheet.dismiss();
        sheet = null;
        pending = account = origin = projectId = "";
        directory = null;
    }

    private DialogUi.Sheet screen(String title, String subtitle, String description) {
        if (sheet != null) sheet.dismiss();
        DialogUi.Sheet next = app.popupUi.create(title, subtitle, description);
        sheet = next;
        next.dialog.setOnDismissListener(d -> { if (sheet == next) sheet = null; });
        return next;
    }

    void open(JSONObject data, String id, String url, JSONObject selected) {
        if (!pending.isEmpty()) return;
        directory = data;
        account = id;
        origin = url;
        owner = data.optBoolean("canContinueCourt");
        if (selected != null) {
            for (JSONObject project : rows(data, "projects"))
                if (selected.optString("id").equals(project.optString("id"))) { overview(project); return; }
            Toast.makeText(app, "项目已变更，请刷新", Toast.LENGTH_SHORT).show();
            return;
        }
        DialogUi.Sheet view = screen("项目设置", "项目记忆与故障接管", "选择一个项目查看设置。");
        for (JSONObject project : rows(data, "projects")) {
            JSONArray routes = project.optJSONArray("failoverRoutes");
            view.content.addView(app.popupUi.actionLink(project.optString("name"),
                    rows(project, "memory").size() + " 条记忆 · " + (routes == null || routes.length() == 0 ?
                            "未设置候补" : routes.length() + " 个候补节点"), () -> overview(project)));
        }
        view.setSecondary("关闭", view::dismiss);
        view.show();
    }

    private static String kindLabel(String kind) {
        return "rule".equals(kind) ? "规则" : "lesson".equals(kind) ? "经验" : "事实";
    }

    private void overview(JSONObject project) {
        projectId = project.optString("id");
        DialogUi.Sheet view = screen(project.optString("name"), "项目记忆与故障接管",
                "项目成员共享记忆。请勿添加密码、密钥或私人资料。");
        Map<String, String> agents = candidates(project, directory);
        List<String> labels = new ArrayList<>();
        for (String route : routes(project)) labels.add(agents.getOrDefault(route, route));
        String policy = labels.isEmpty() ? "未启用" : String.join(" → ", labels);
        JSONObject room = project.optJSONObject("coordinatorRoom");
        if (room != null && "three-provinces".equals(room.optString("template"))) {
            String label = room.optBoolean("managed") ? "候补节点顺序" : "候补节点顺序（开启托管后生效）";
            if (owner) view.content.addView(app.popupUi.actionLink(label, policy, () -> failover(project, agents)));
            else view.content.addView(app.popupUi.label(label + " · " + policy));
            if (owner) view.content.addView(app.popupUi.actionLink("托管 4.0 · 执行限额与权限",
                    "时限、并行、返工与写入接管", () -> limits(project)));
        }
        List<JSONObject> notes = rows(project, "memory");
        view.content.addView(app.popupUi.label("长期记忆 · " + notes.size() + " / 32"));
        for (JSONObject note : notes) {
            String title = kindLabel(note.optString("kind")) + " · " + note.optString("author") + " · " +
                    ChatSurfaceUi.formatTime(note.optLong("updatedAt"));
            if (owner) view.content.addView(app.popupUi.actionLink(title, note.optString("text"), () -> edit(project, note)));
            else view.content.addView(app.popupUi.label(title + "\n" + note.optString("text")));
        }
        if (owner && notes.size() < 32) view.setPrimary("添加记忆", () -> edit(project, null));
        view.setSecondary("关闭", view::dismiss);
        view.show();
    }

    void capture(JSONObject data, String id, String url, JSONObject project, String receipt) {
        if (!pending.isEmpty() || !data.optBoolean("canContinueCourt")) return;
        directory = data;
        account = id;
        origin = url;
        owner = true;
        projectId = project.optString("id");
        edit(project, null, receipt);
    }

    private void edit(JSONObject project, JSONObject note) { edit(project, note, ""); }

    private void edit(JSONObject project, JSONObject note, String receipt) {
        boolean create = note == null;
        DialogUi.Sheet view = screen(project.optString("name"), create ? "添加记忆" : "编辑记忆",
                receipt.isEmpty() ? "记忆会共享给本项目成员，请勿包含私密信息。" :
                        "来自执行回执" + (receipt.length() > 1200 ? "（已截取前 1200 字）" : "") + "，请核对并移除敏感信息后保存。");
        RadioGroup group = new RadioGroup(app);
        group.setOrientation(RadioGroup.HORIZONTAL);
        String[] kinds = {"rule","fact","lesson"};
        for (String kind : kinds) {
            RadioButton button = new RadioButton(app);
            button.setId(android.view.View.generateViewId());
            button.setText(kindLabel(kind));
            button.setTag(kind);
            button.setTextColor(AppPalette.read(app).text);
            group.addView(button);
            if (kind.equals(create ? "fact" : note.optString("kind"))) button.setChecked(true);
        }
        view.content.addView(group);
        EditText text = app.popupUi.field("输入已核实的项目信息，最多 1200 字", create ? receipt.substring(0, Math.min(receipt.length(), 1200)) : note.optString("text"), true);
        text.setFilters(new InputFilter[]{ new InputFilter.LengthFilter(1200) });
        view.content.addView(text);
        if (!create) view.content.addView(app.popupUi.actionLink("删除记忆", "再次点确认后删除", () -> {
            if (!pending.isEmpty()) return;
            DialogUi.Sheet confirm = screen(project.optString("name"), "从项目记忆移除？", note.optString("text"));
            confirm.setSecondary("取消", () -> edit(project, note));
            confirm.setPrimary("确认删除", () -> send("collab.deleteMemory", note, null, null, null));
            confirm.show();
        }));
        view.setPrimary("保存", () -> {
            String value = text.getText().toString().trim();
            if (value.isEmpty()) { view.setError("请填写记忆内容"); return; }
            String kind = (String) group.findViewById(group.getCheckedRadioButtonId()).getTag();
            send("collab.saveMemory", note, kind, value, null);
        });
        view.setSecondary("返回", () -> { if (pending.isEmpty()) overview(project); });
        view.show();
    }

    private static List<String> routes(JSONObject project) {
        List<String> result = new ArrayList<>();
        JSONArray ids = project.optJSONArray("failoverRoutes");
        if (ids != null) for (int i = 0; i < ids.length(); i++) result.add(ids.optString(i));
        return result;
    }

    static Map<String, String> candidates(JSONObject project, JSONObject data) {
        Map<String, String> devices = new LinkedHashMap<>();
        for (JSONObject member : rows(project, "members")) {
            String id = member.optString("deviceId");
            if (!member.optBoolean("enabled") || id.isEmpty() || id.startsWith("api:")) continue;
            for (JSONObject agent : rows(data, "agentCatalog")) {
                if (!id.equals(agent.optString("id"))) continue;
                String runtime = agent.optString("runtime");
                if ("codex".equals(runtime) || "antigravity".equals(runtime))
                    devices.put(id, agent.optString("name", id));
            }
        }
        return devices;
    }

    private CheckBox grant(DialogUi.Sheet view, String label, boolean checked) {
        CheckBox box = new CheckBox(app);
        box.setText(label);
        box.setTextColor(app.popupUi.label(label).getCurrentTextColor());
        box.setChecked(checked);
        view.content.addView(box);
        return box;
    }

    private void limits(JSONObject project) {
        DialogUi.Sheet view = screen(project.optString("name"), "托管 4.0 · 执行限额与权限",
                "整轮从拟案到汇总共用时限。到期后停止新派工，已运行的步骤先核对结果。");
        JSONObject policy = project.optJSONObject("managedPolicy");
        if (policy == null) policy = new JSONObject();
        String[] keys = {"maxMinutes", "maxParallel", "maxReworks", "maxRepeated"};
        String[] names = {"整轮时限（分钟）", "同时执行数", "最多返工次数", "相同错误停止次数"};
        int[] defaults = {120, 4, 2, 2}, min = {5, 1, 0, 2}, max = {480, 6, 3, 4};
        EditText[] fields = new EditText[keys.length];
        for (int i = 0; i < keys.length; i++) {
            view.content.addView(app.popupUi.label(names[i] + " · " + min[i] + "–" + max[i]));
            EditText field = app.popupUi.field(names[i], String.valueOf(policy.optInt(keys[i], defaults[i])), false);
            field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            fields[i] = field;
            view.content.addView(field);
        }
        CheckBox diagnostics = grant(view, "自动检查 Android SDK、Java 和 ADB（只读）", policy.optBoolean("diagnostics", true));
        CheckBox transfer = grant(view, "允许候补接管已停止的写入", policy.optBoolean("writeTransfer"));
        transfer.setEnabled(project.optJSONObject("coordinatorRoom").optBoolean("managed") && !routes(project).isEmpty());
        view.content.addView(app.popupUi.label(transfer.isEnabled()
                ? "原进程已停止且门下省退回后，候补只在同一基线的新工作树接收可核对的文本补丁。结果不明时暂停。"
                : "先开启托管并保存候补节点，再授权写入接管。"));
        view.setPrimary("保存托管设置", () -> {
            try {
                JSONObject values = new JSONObject().put("diagnostics", diagnostics.isChecked())
                        .put("writeTransfer", transfer.isEnabled() && transfer.isChecked());
                for (int i = 0; i < keys.length; i++) {
                    int value;
                    try { value = Integer.parseInt(fields[i].getText().toString()); }
                    catch (NumberFormatException invalid) { value = -1; }
                    if (value < min[i] || value > max[i]) {
                        fields[i].requestFocus();
                        view.setError(names[i] + "请输入 " + min[i] + "–" + max[i] + " 的整数");
                        return;
                    }
                    values.put(keys[i], value);
                }
                save("collab.setManagedPolicy", new JSONObject().put("projectId", projectId).put("policy", values));
            } catch (JSONException error) { view.setError("无法保存托管设置，请刷新后重试"); }
        });
        view.setSecondary("返回", () -> { if (pending.isEmpty()) overview(project); });
        view.show();
    }

    private void failover(JSONObject project, Map<String, String> agents) {
        DialogUi.Sheet view = screen(project.optString("name"), "候补节点顺序",
                "默认仅托管只读步骤可接管。写入接管须另行授权。按点选顺序候补，最多 4 个。再点移除，全部移除即关闭。");
        List<String> order = routes(project);
        drawRoutes(view, agents, order);
        view.setPrimary("保存", () -> send("collab.setFailover", null, null, null, order));
        view.setSecondary("返回", () -> { if (pending.isEmpty()) overview(project); });
        view.show();
    }

    private void drawRoutes(DialogUi.Sheet view, Map<String, String> agents, List<String> order) {
        view.content.removeAllViews();
        for (String id : order) {
            String name = agents.getOrDefault(id, id + "（当前不可用）");
            view.content.addView(app.popupUi.actionLink((order.indexOf(id) + 1) + " · " + name, "移除候补", () -> {
                if (!pending.isEmpty()) return;
                order.remove(id);
                drawRoutes(view, agents, order);
            }));
        }
        for (Map.Entry<String,String> agent : agents.entrySet()) {
            if (order.contains(agent.getKey())) continue;
            view.content.addView(app.popupUi.actionLink(agent.getValue(), "加入候补", () -> {
                if (!pending.isEmpty()) return;
                if (order.size() >= 4) { view.setError("最多选择 4 个候补节点"); return; }
                order.add(agent.getKey());
                drawRoutes(view, agents, order);
            }));
        }
        if (agents.isEmpty()) view.content.addView(app.popupUi.label("请先在项目中启用 Codex 或 agy 连接器。"));
    }

    private void send(String command, JSONObject note, String kind, String text, List<String> routes) {
        if (sheet == null || !owner || !pending.isEmpty()) return;
        try {
            JSONObject payload = new JSONObject().put("projectId", projectId);
            if (note != null) payload.put("id", note.getString("id")).put("expectedAt", note.getLong("updatedAt"));
            if (kind != null) payload.put("kind", kind).put("text", text);
            if (routes != null) payload.put("routes", new JSONArray(routes));
            save(command, payload);
        } catch (JSONException e) { sheet.setError("项目记录不完整，请刷新后重试"); }
    }

    private void save(String command, JSONObject payload) {
        if (sheet == null || !owner || !pending.isEmpty()) return;
        pending = UUID.randomUUID().toString();
        sheet.setBusy(true, "正在保存…");
        app.js("researchRequest(" + JSONObject.quote(command) + "," + payload + "," + JSONObject.quote(pending)
                + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
    }

    boolean event(JSONObject event) {
        if (pending.isEmpty() || !pending.equals(event.optString("requestId"))) return false;
        pending = "";
        JSONObject data = event.optJSONObject("data"), project = data == null ? null : data.optJSONObject("project");
        if (sheet != null) {
            sheet.setBusy(false, "");
            if (!event.optBoolean("ok") || project == null || !projectId.equals(project.optString("id")))
                sheet.setError("未确认保存，项目可能已更新。请先复制修改内容，关闭后重新打开查看。");
            else {
                overview(project);
                Toast.makeText(app, "项目设置已保存", Toast.LENGTH_SHORT).show();
            }
        }
        refresh.run();
        return true;
    }
}
