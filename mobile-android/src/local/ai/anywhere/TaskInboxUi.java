package local.ai.anywhere;

import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Foreground cross-conversation inbox for the currently connected computer. */
final class TaskInboxUi {
    private final MainActivity app;
    private final Button approvalEntry, runningEntry;
    private String openState = "approval";
    private DialogUi.Sheet sheet;
    private TextView syncLabel;
    private JSONArray rows = new JSONArray();
    private String status = "offline", reason = "", account = "", snapshotDevice = "";
    private long checkedAt;

    TaskInboxUi(MainActivity app, Button approvalEntry, Button runningEntry) {
        this.app = app;
        this.approvalEntry = approvalEntry;
        this.runningEntry = runningEntry;
        updateEntry();
    }

    void authenticated(String accountId) {
        if (!account.equals(accountId)) clear();
        account = accountId;
    }

    void clear() {
        rows = new JSONArray();
        snapshotDevice = "";
        checkedAt = 0;
        status = "offline";
        reason = "";
        render();
    }

    void beginSync() {
        rows = new JSONArray();
        status = "syncing";
        reason = "";
        render();
    }

    void refresh() {
        if (app.ready && app.engineLoaded) app.js("refreshTaskInbox()");
    }

    void receive(JSONObject event) {
        if (!app.relayAuthenticated || !app.ready || !app.isCurrentRelay(event)
                || !account.equals(event.optString("teamAccountId"))
                || !app.selectedDeviceId.equals(event.optString("deviceId"))) return;
        String nextStatus = event.optString("status");
        JSONArray nextRows = event.optJSONArray("rows");
        if (nextRows == null) nextRows = new JSONArray();
        String nextReason = event.optString("reason");
        if (nextStatus.equals("synced") || (nextStatus.equals("unavailable") && nextRows.length() > 0)) {
            checkedAt = System.currentTimeMillis();
        }
        boolean changed = !status.equals(nextStatus) || !reason.equals(nextReason)
                || !rows.toString().equals(nextRows.toString()) || !app.selectedDeviceId.equals(snapshotDevice);
        snapshotDevice = app.selectedDeviceId;
        rows = nextRows;
        status = nextStatus;
        reason = nextReason;
        if (changed) render();
        else if (syncLabel != null) syncLabel.setText(syncText());
    }

    void close() {
        if (sheet != null) sheet.dismiss();
    }

    void open(String state) {
        if (sheet != null) return;
        openState = state;
        sheet = app.popupUi.create(null, "approval".equals(state) ? "待审批任务" : "运行中的任务", null);
        sheet.dialog.setOnDismissListener(ignored -> { sheet = null; syncLabel = null; });
        sheet.setSecondary("切换电脑", () -> { close(); app.devices(); });
        sheet.setPrimary("刷新", this::refresh);
        render();
        sheet.show();
        refresh();
    }

    private int count(String state) {
        int count = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && state.equals(row.optString("state"))) count++;
        }
        return count;
    }

    private void updateEntry() {
        updateCount(approvalEntry, "待审批", count("approval"));
        updateCount(runningEntry, "运行中", count("running"));
    }

    private void updateCount(Button button, String label, int count) {
        boolean exact = "synced".equals(status);
        String number = exact ? String.valueOf(count) : count > 0 ? count + "+" : "—";
        String title = label + " " + number;
        if (!title.contentEquals(button.getText())) {
            button.setText(title);
            String detail = exact ? count + " 条" : count > 0 ? "至少 " + count + " 条" : "数量待确认";
            button.setContentDescription("查看" + label + "任务，" + detail);
        }
    }

    private String syncText() {
        if (!app.relayAuthenticated) return "手机未连接中继，暂时无法查看任务";
        if (app.selectedDeviceId.isEmpty()) return "选择一台电脑查看它的任务";
        String name = app.prefs.getString("deviceName:" + app.selectedDeviceId, app.selectedDeviceId);
        String info;
        if ("synced".equals(status)) {
            info = "最近同步 " + ChatSurfaceUi.formatTime(checkedAt);
        } else if ("unavailable".equals(status)) {
            if ("legacy".equals(reason)) info = "当前连接器仅能核实部分任务，更新连接器后可查看完整列表";
            else if ("partial".equals(reason)) info = "部分会话状态尚未核实，可刷新重试";
            else info = "未能读取任务状态，可刷新重试";
        } else if (app.selectingDevice || "syncing".equals(status)) info = "正在同步任务…";
        else info = "尚未连接电脑，任务状态暂不可用";
        return name + " · " + info;
    }

    private void render() {
        updateEntry();
        if (sheet == null) return;
        sheet.content.removeAllViews();
        syncLabel = app.popupUi.label(syncText());
        sheet.content.addView(syncLabel);
        sheet.setPrimaryEnabled(app.ready);
        if ("synced".equals(status) && count(openState) == 0) {
            sheet.content.addView(app.popupUi.label("approval".equals(openState) ? "暂无待审批的会话" : "暂无运行中的会话"));
        }
        addGroup(openState);
    }

    private void addGroup(String state) {
        final String device = snapshotDevice;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !state.equals(row.optString("state"))) continue;
            String id = row.optString("threadId");
            String title = row.optString("title").trim();
            final String name = title.isEmpty() ? id : title;
            View card = app.popupUi.actionLink(name, "approval".equals(state) ? "查看审批请求" : "查看会话进度", () -> {
                if (!app.ready || !device.equals(app.selectedDeviceId)) { render(); return; }
                close();
                app.openTaskConversation(id, name);
            });
            sheet.content.addView(card);
        }
    }
}
