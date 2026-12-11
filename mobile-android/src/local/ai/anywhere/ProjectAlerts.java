package local.ai.anywhere;

import android.app.*;
import android.content.*;
import org.json.JSONObject;
import java.util.UUID;

/** Only the signed-in WebView may provision a scoped, counts-only background credential. */
final class ProjectAlerts {
    static final String PREF = "project_alerts_v1";
    static final String OPEN = "local.ai.anywhere.OPEN_PROJECT_ALERTS";
    static final String CHANNEL = "project_updates";
    private final MainActivity app;
    private String account="", origin="", pending="";
    private boolean openAfterLogin;

    ProjectAlerts(MainActivity app) { this.app=app; }

    static SharedPreferences prefs(Context app) { return app.getSharedPreferences(PREF, Context.MODE_PRIVATE); }
    void receive(Intent intent) {
        if (intent == null || !OPEN.equals(intent.getAction())) return;
        intent.setAction(null);
        openAfterLogin=true;
        openIfReady();
    }
    private void openIfReady() {
        if (!account.isEmpty() && openAfterLogin && app.relayAuthenticated) {
            openAfterLogin=false;
            app.taskCenter.open(false);
        }
    }
    void authenticated(String id,String relay) {
        SharedPreferences store=prefs(app);
        if (!id.equals(store.getString("account",id)) || !relay.equals(store.getString("origin",relay))) clear();
        account=id; origin=relay; pending="";
        sync();
        openIfReady();
    }

    void clear() {
        account=origin=pending="";
        ProjectAlertJob.disable(app);
    }
    void sync() {
        if (!app.notifications.canNotify()) {
            if (prefs(app).contains("credential") && app.relayAuthenticated && !account.isEmpty())
                send("collab.alertDisable");
            ProjectAlertJob.disable(app);
            pending="";
            return;
        }
        if (account.isEmpty() || !app.relayAuthenticated || !origin.startsWith("https://")) return;
        if (!prefs(app).contains("credential")) {
            if (pending.isEmpty()) send("collab.alertRegister");
        } else {
            ProjectAlertJob.schedule(app);
            ProjectAlertJob.refresh(app);
        }
    }
    private void send(String action) {
        pending="alerts-"+UUID.randomUUID();
        app.js("researchRequest("+JSONObject.quote(action)+",{},"+JSONObject.quote(pending)+","+
                JSONObject.quote(account)+","+JSONObject.quote(origin)+")");
    }
    boolean event(JSONObject e) {
        if ("researchChanged".equals(e.optString("type"))) {
            if (app.notifications.canNotify() && prefs(app).contains("credential")) ProjectAlertJob.refresh(app);
            return false;
        }
        if (!e.optString("requestId").startsWith("alerts-")) return false;
        if (!pending.equals(e.optString("requestId"))) return true;
        pending="";
        JSONObject data=e.optJSONObject("data");
        if (!app.notifications.canNotify() || !account.equals(e.optString("teamAccountId")) ||
            !origin.equals(e.optString("relayOrigin")) || !e.optBoolean("ok") || data==null) return true;
        String token=data.optString("token","");
        if (!token.matches("[a-zA-Z0-9_-]{43}")) return true;
        prefs(app).edit().putString("credential",token).putString("account",account)
            .putString("origin",origin).putLong("since",data.optLong("seq")).apply();
        ProjectAlertJob.schedule(app);
        return true;
    }

    void options(DialogUi.Sheet sheet) {
        if (!app.notifications.canNotify()) {
            sheet.content.addView(app.text("允许通知后，系统会在联网时定期补收项目提醒。",13));
            return;
        }
        boolean registered=prefs(app).contains("credential");
        boolean live=prefs(app).getBoolean("live",false);
        sheet.content.addView(app.text(registered ?
            "项目提醒已开启。系统定期补收完成、受阻和审批提醒。实时提醒会保留常驻通知并增加耗电。" :
            "联网登录后可开启项目提醒。已登录时可点击重试。",13));
        sheet.content.addView(app.button(registered ? (live ? "关闭后台实时提醒" : "开启后台实时提醒") : "重新连接项目提醒",()->{
            if (!registered) sync();
            else if (live) ProjectAlertService.stop(app);
            else ProjectAlertService.start(app);
            sheet.dismiss();
        }));
    }
}
