package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Normal owner-user chat/HTTPS/tools, with only script-created managed-profile fixtures. */
public final class LocalAgentProfileAppsSmoke extends Instrumentation {
    private static final String PACKAGE=HandoffFixtureProvider.PACKAGE,LABEL=HandoffFixtureProvider.LABEL,KEY="profile-chat-fixture-only";
    private static final String SHARE_DRAFT="仅交给个人资料的备选入口：中文草稿。\n保留第二行与表情 📝；没有发送给任何人。";
    private enum Scenario{FLOW,CURRENT_OPEN,CURRENT_DETAILS,WORK_DETAILS,CANCEL_SEARCH,CANCEL_OPEN,CANCEL_DETAILS}
    private final AtomicInteger checks=new AtomicInteger(),requests=new AtomicInteger();
    private int profile;private String mode,workProfile,stage="guard",nonce,lastAction="";private volatile JSONObject currentRow,workRow;
    private Activity activity;private Object chat,tools,credentials;private SSLContext tls;private Bundle report;
    @Override public void onCreate(Bundle args){super.onCreate(args);profile=Integer.parseInt(args.getString("profile","-1"));mode=args.getString("mode","all");workProfile=args.getString("profileToken","");start();}
    @Override public void onStart(){report=new Bundle();SSLSocketFactory original=HttpsURLConnection.getDefaultSSLSocketFactory();boolean seeded=false;
        try{
            LocalAgentCalendarSmoke.guard(this);check(profile>0&&Process.myUid()>=10000&&Process.myUid()<100000,"normal owner app in isolated fixture");
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat=field(activity,"localAgentUi");tools=field(chat,"tools");credentials=field(chat,"credentials");
            check(!(Boolean)field(activity,"ready")&&((String)field(activity,"server")).isEmpty()&&method(credentials,"load").invoke(credentials)==null,"no real account or model config");
            tls=ChatModelFixture.tls(getContext());HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());seeded=true;
            nonce=UUID.randomUUID().toString().replace("-","");receipt("begin");
            if(mode.equals("all")){
                LauncherApps launcher=activity.getSystemService(LauncherApps.class);UserManager users=activity.getSystemService(UserManager.class);int others=0;
                for(UserHandle user:launcher.getProfiles())if(!user.equals(Process.myUserHandle())){others++;workProfile="serial:"+users.getSerialNumberForUser(user);}
                check(others==1&&workProfile.matches("serial:[0-9]+"),"one script-created associated profile with public serial");
                for(Scenario scenario:Scenario.values())runScenario(scenario);
                multiShareModel();multiLaunchModel();method(credentials,"clear").invoke(credentials);seeded=false;nativeEntry();multiShareNative();multiLaunchNative();
                report.putBoolean("same_package_distinct_users",true);report.putBoolean("current_work_status_version_boundary",true);report.putBoolean("profile_disclosure_separate",true);
                report.putBoolean("cancel_no_external_action",true);report.putBoolean("native_work_filter_and_details",true);
                report.putBoolean("multiple_share_entries_explicit_owner_component",true);
                report.putBoolean("multiple_launch_entries_and_legacy_owner_only",true);
            }else{check((mode.equals("unavailable")||mode.equals("removed")||mode.equals("disabled")||mode.equals("suspended"))&&workProfile.matches("serial:[0-9]+"),"explicit script-owned profile fixture token");if(mode.equals("disabled")||mode.equals("suspended")){changedStatus();report.putBoolean("actual_profile_package_flags",true);}else{unavailable();report.putBoolean("unavailable_profile_no_personal_fallback",true);}}
            report.putBoolean("ok",true);
        }catch(Throwable failure){report.putBoolean("ok",false);report.putString("stage",stage);report.putString("last_ui_action",lastAction);for(int i=0;failure!=null&&i<5;i++,failure=failure.getCause())report.putString("error_"+i,failure.toString());}
        finally{HttpsURLConnection.setDefaultSSLSocketFactory(original);try{if(nonce!=null){check(receipt("clear").getInt("count")==0,"owner receiver fixture cleared");report.putBoolean("receiver_fixture_cleared",true);}if(seeded)method(credentials,"clear").invoke(credentials);}catch(Exception failure){report.putBoolean("ok",false);report.putString("cleanup_error",failure.toString());}}
        report.putInt("assertions",checks.get());report.putInt("https_requests",requests.get());report.putString("mode",mode);report.putString("work_profile",workProfile);report.putInt("profile_user",profile);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void runScenario(Scenario scenario)throws Exception{
        stage=scenario.name();receipt("begin");String question="隔离工作资料验收 "+scenario+"：仅处理测试接收器。",answer="资料验收完成 "+scenario;
        int rounds=scenario==Scenario.FLOW?6:3;
        withModel(rounds,question,(round,request)->respond(scenario,round,question,answer,request),()->{
            if(scenario==Scenario.FLOW)consent("search_installed_apps",true,"允许本轮 Agent 查询手机应用？");
            consent("search_profile_apps",scenario!=Scenario.CANCEL_SEARCH,"允许本轮 Agent 查询工作资料里的应用？");
            if(scenario!=Scenario.CANCEL_SEARCH){
                boolean details=scenario==Scenario.CURRENT_DETAILS||scenario==Scenario.WORK_DETAILS||scenario==Scenario.CANCEL_DETAILS;
                boolean current=scenario==Scenario.CURRENT_OPEN||scenario==Scenario.CURRENT_DETAILS;
                boolean accepted=scenario!=Scenario.CANCEL_OPEN&&scenario!=Scenario.CANCEL_DETAILS;
                long rowsUntil=SystemClock.elapsedRealtime()+12000;while((currentRow==null||workRow==null)&&SystemClock.elapsedRealtime()<rowsUntil)SystemClock.sleep(50);
                check(currentRow!=null&&workRow!=null,"model received both profile rows before action confirmation");
                JSONObject target=current?currentRow:workRow;
                consent(details?"open_app_details":"open_profile_app",accepted,PACKAGE,target.getString("profile_label"));
                if(accepted){int user=current?0:profile;String expected=details?"com.android.settings":PACKAGE;
                    awaitText(details?LABEL:"实际用户：UserHandle{"+user+"}",expected);report.putString((details?"details_":"foreground_")+user,foreground(user,expected));
                    if(details)LocalAgentCalendarSmoke.click(this,"Navigate up","向上导航");else LocalAgentCalendarSmoke.click(this,"返回 AI Anywhere");awaitText(null,"local.ai.anywhere");
                }
            }
        });
        awaitAnswer(answer);
        if(scenario==Scenario.CANCEL_SEARCH||scenario==Scenario.CANCEL_OPEN||scenario==Scenario.CANCEL_DETAILS){check(receipt("status").getInt("count")==0,"cancel never starts owner fallback receiver");check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"cancel leaves original owner conversation foreground");}
    }
    private JSONObject respond(Scenario scenario,int round,String question,String answer,JSONObject request)throws Exception{
        JSONArray messages=request.getJSONArray("messages");JSONObject last=messages.getJSONObject(messages.length()-1);
        if(round==0)check(question.equals(last.optString("content")),"normal composer question reaches local model");else check("tool".equals(last.optString("role"))&&("profile"+(round-1)).equals(last.optString("tool_call_id")),"tool result is paired with its requested call");
        if(scenario==Scenario.FLOW){
            if(round==0)return tool(round,"search_installed_apps",query());
            if(round==1){JSONArray apps=new JSONObject(last.getString("content")).getJSONArray("apps");check(apps.length()==1&&apps.getJSONObject(0).getBoolean("current_profile"),"default discovery only exposes current copy");currentRow=apps.getJSONObject(0);return tool(round,"read_app_status",target(currentRow,false));}
            if(round==2){status(new JSONObject(last.getString("content")),true);return tool(round,"search_profile_apps",query());}
            if(round==3){rows(last.getString("content"));return tool(round,"read_app_status",target(workRow,false));}
            if(round==4){status(new JSONObject(last.getString("content")),false);return tool(round,"open_profile_app",target(workRow,true));}
            check(last.getString("content").contains("系统")&&!last.getString("content").contains("未执行"),"work launch actual handoff receipt");return answer(answer);
        }
        if(round==0)return tool(round,"search_profile_apps",query());
        if(scenario==Scenario.CANCEL_SEARCH){check(last.getString("content").contains("取消")&&!last.getString("content").contains("\"apps\""),"declined work discovery remains private");return round==1?tool(round,"search_profile_apps",query()):answer(answer);}
        if(round==1){rows(last.getString("content"));boolean current=scenario==Scenario.CURRENT_OPEN||scenario==Scenario.CURRENT_DETAILS;boolean details=scenario==Scenario.CURRENT_DETAILS||scenario==Scenario.WORK_DETAILS||scenario==Scenario.CANCEL_DETAILS;return tool(round,details?"open_app_details":"open_profile_app",target(current?currentRow:workRow,true));}
        String result=last.getString("content");if(scenario==Scenario.CANCEL_OPEN||scenario==Scenario.CANCEL_DETAILS)check(result.contains("取消"),"model receives actual cancellation");else check(result.contains("系统")&&!result.contains("未执行"),"actual confirmed handoff reaches model");return answer(answer);
    }
    private void rows(String content)throws Exception{
        JSONArray apps=new JSONObject(content).getJSONArray("apps");check(apps.length()==2,"same exact package appears once in each accessible profile");currentRow=null;workRow=null;
        for(int i=0;i<apps.length();i++){JSONObject row=apps.getJSONObject(i);check(PACKAGE.equals(row.getString("package"))&&LABEL.equals(row.getString("label")),"real package and label preserved for both copies");if(row.getBoolean("current_profile"))currentRow=row;else workRow=row;}
        check(currentRow!=null&&workRow!=null&&"current".equals(currentRow.getString("profile"))&&workProfile.equals(workRow.getString("profile")),"returned profile serial matches ordinary UserManager API");
        check(currentRow.getBoolean("can_share")&&!workRow.getBoolean("can_share"),"work copy has no cross-profile share capability");
        JSONArray activities=workRow.getJSONArray("activities");check(activities.length()==1&&activities.getJSONObject(0).getString("component").contains(HandoffFixtureActivity.class.getName()),"work result carries real concrete launcher entry");
    }
    private void status(JSONObject result,boolean current)throws Exception{
        check(result.getBoolean("ok")&&PACKAGE.equals(result.getString("package"))&&(current?"current":workProfile).equals(result.getString("profile")),"app status is bound to exact profile and package");
        check(result.getBoolean("enabled")&&!result.getBoolean("suspended")&&result.getInt("target_sdk")==35,"actual enabled and SDK fields returned");
        if(current)check("qa-profile-1".equals(result.getString("version_name"))&&result.getLong("version_code")==1,"current profile reports actual fixture version");
        else check(result.isNull("version_name")&&result.isNull("version_code"),"work profile never borrows owner package version");
        check(receipt("status").getInt("count")==0,"read-only status starts no owner activity");check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"status query opens no other interface");
    }
    private void unavailable()throws Exception{
        stage=mode;String question="隔离验收已不可用资料，不能回落个人副本。",answer="资料不可用，本次没有打开个人副本。";
        withModel(4,question,(round,request)->{
            JSONArray messages=request.getJSONArray("messages");JSONObject last=messages.getJSONObject(messages.length()-1);
            JSONObject target=new JSONObject().put("package",PACKAGE).put("profile",workProfile).put("component",PACKAGE+"/"+HandoffFixtureActivity.class.getName());
            if(round==0)return tool(round,"search_profile_apps",query());
            if(round==1){check(new JSONObject(last.getString("content")).has("apps"),"current turn profile discovery explicitly authorized before stale target test");return tool(round,"open_profile_app",target);}
            String text=last.getString("content");check((text.contains("不可用")||text.contains("无法")||text.contains("不存在")||text.contains("锁定")||text.contains("停止")||text.contains("未解锁")||text.contains("没有")||text.contains("移除"))&&!text.contains("系统已接受"),"unavailable profile produces bounded refusal");
            return round==2?tool(round,"open_app_details",target):answer(answer);
        },()->consent("search_profile_apps",true,"允许本轮 Agent 查询工作资料里的应用？"));
        awaitAnswer(answer);check(receipt("status").getInt("count")==0,"stale profile never falls back to current receiver");check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"unavailable profile never opens owner app details");
    }
    private void changedStatus()throws Exception{
        stage=mode;String question="隔离验收工作副本实际应用状态 "+mode,answer="已核实工作副本与个人副本的不同状态。";
        withModel(4,question,(round,request)->{
            JSONArray messages=request.getJSONArray("messages");JSONObject last=messages.getJSONObject(messages.length()-1);
            if(round==0)return tool(round,"search_profile_apps",query());
            if(round==1){JSONObject found=new JSONObject(last.getString("content"));check(found.has("apps"),"profile discovery was explicitly authorized");return tool(round,"read_app_status",new JSONObject().put("package",PACKAGE).put("profile",workProfile));}
            JSONObject result=new JSONObject(last.getString("content"));
            if(round==2){check(result.getBoolean("ok")&&workProfile.equals(result.getString("profile")),"status reads exact changed work copy");check(result.getBoolean("enabled")==!mode.equals("disabled")&&result.getBoolean("suspended")==mode.equals("suspended"),"real managed-profile enabled/suspended mutation observed");check(result.isNull("version_name")&&result.isNull("version_code"),"changed work status does not borrow version");return tool(round,"read_app_status",new JSONObject().put("package",PACKAGE).put("profile","current"));}
            status(result,true);return answer(answer);
        },()->consent("search_profile_apps",true,"允许本轮 Agent 查询工作资料里的应用？"));
        awaitAnswer(answer);check(receipt("status").getInt("count")==0,"status comparison never opens receiver");
    }
    private void multiShareModel()throws Exception{
        for(boolean approve:new boolean[]{false,true}){
            stage="model_multiple_share_"+(approve?"choose":"cancel");receipt("begin");int original=receipt("status").getInt("alias_state");receipt("enable_share_alias");
            try{
                check(activity.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(PACKAGE),0).size()==2,"two real current-profile share receivers enabled only for this fixture");
                String question="隔离验收：将这段草稿交给个人资料指定入口。",answer=approve?"已交接个人资料的指定入口，没有代为发送。":"已取消选择，没有交接。";
                withModel(3,question,(round,request)->{
                    JSONArray messages=request.getJSONArray("messages");JSONObject last=messages.getJSONObject(messages.length()-1);
                    if(round==0)return tool(round,"search_installed_apps",query());
                    if(round==1){check(new JSONObject(last.getString("content")).getJSONArray("apps").length()==1,"current discovery still contains one app despite two share receivers");return tool(round,"share_text_to_app",new JSONObject().put("package",PACKAGE).put("text",SHARE_DRAFT));}
                    String result=last.getString("content");check(approve?result.contains("草稿")&&result.contains("未确认发送"):result.contains("取消"),"model observes selected handoff or cancelled choice");return answer(answer);
                },()->{
                    consent("search_installed_apps",true,"允许本轮 Agent 查询手机应用？");
                    consent("share_text_to_app",true,PACKAGE,SHARE_DRAFT);node("选择当前资料的入口",false);
                    node(HandoffFixtureProvider.ALTERNATE,true);check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"model multiple-entry selector belongs to AI Anywhere, not system Sharesheet");
                    if(!approve){click("取消");return;}
                    clickNode(node(HandoffFixtureProvider.ALTERNATE,true));
                    verifyAlternateReceipt("model");
                });awaitAnswer(answer);if(!approve)check(receipt("status").getInt("count")==0,"model entry-selection cancellation makes zero external intents");
            }finally{check(receipt("restore_share_alias").getInt("alias_state")==original,"model fixture restores original alias enable state");}
        }
    }
    private void multiShareNative()throws Exception{
        stage="native_multiple_share";int before=requests.get();receipt("begin");int original=receipt("status").getInt("alias_state");receipt("enable_share_alias");
        try{
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("手机应用");AccessibilityNodeInfo search=node("按应用名称或包名查找",false);Bundle query=new Bundle();query.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,PACKAGE);check(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,query),"native multiple share app selected");
            click("选择应用："+LABEL+"，"+PACKAGE+"，"+currentRow.getString("profile_label"));click("分享文字到此应用");AccessibilityNodeInfo input=node("要分享的文字",false);Bundle draft=new Bundle();draft.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,SHARE_DRAFT);check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,draft),"native full share draft entered");
            click("预览分享");node("选择文字接收入口",false);node("选择文字接收入口："+HandoffFixtureProvider.ALTERNATE_LABEL+"，"+PACKAGE+"/"+HandoffFixtureProvider.ALTERNATE,false);
            check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"native selector stays within owner app");click("取消");node(SHARE_DRAFT,false);check(receipt("status").getInt("count")==0,"native cancelled choice preserves draft and makes no external handoff");
            click("预览分享");click("选择文字接收入口："+HandoffFixtureProvider.ALTERNATE_LABEL+"，"+PACKAGE+"/"+HandoffFixtureProvider.ALTERNATE);node("确认分享文字",false);node(SHARE_DRAFT,true);node(HandoffFixtureProvider.ALTERNATE_LABEL,true);check(receipt("status").getInt("count")==0,"choosing entry alone does not launch external app");click("交给接收应用");verifyAlternateReceipt("native");
            check(requests.get()==before&&method(credentials,"load").invoke(credentials)==null,"native share selection makes no model request");
        }finally{check(receipt("restore_share_alias").getInt("alias_state")==original,"native fixture restores original alias enable state");}
    }
    private void verifyAlternateReceipt(String source)throws Exception{
        awaitText("实际用户：UserHandle{0}",PACKAGE);Bundle actual=receipt("status");check(actual.getInt("count")==1&&SHARE_DRAFT.equals(actual.getString("text")),"chosen alias received exactly one unchanged Chinese draft");
        check((PACKAGE+"/"+HandoffFixtureProvider.ALTERNATE).equals(actual.getString("component"))&&Intent.ACTION_SEND.equals(actual.getString("action"))&&"text/plain".equals(actual.getString("type")),"actual explicit alias ACTION_SEND receiver");
        report.putString(source+"_multiple_share_owner",foreground(0,PACKAGE));LocalAgentCalendarSmoke.click(this,"返回 AI Anywhere");awaitText(null,"local.ai.anywhere");
    }
    private void multiLaunchModel()throws Exception{
        String[] names={"open_app_package","open_app_package","open_named_app","select_installed_app"};
        for(int index=0;index<names.length;index++){final String toolName=names[index];final boolean approve=index!=0;stage="model_multiple_launch_"+toolName+"_"+approve;receipt("begin");int original=receipt("status").getInt("launch_alias_state");receipt("enable_launch_alias");
            try{
                String question="隔离验收个人资料的同名应用入口 "+toolName,answer=approve?"已打开所选个人资料入口。":"已取消入口选择。";
                withModel(2,question,(round,request)->{
                    if(round==0)return tool(round,toolName,toolName.equals("open_named_app")?new JSONObject().put("name",LABEL):toolName.equals("open_app_package")?new JSONObject().put("package",PACKAGE):new JSONObject());
                    JSONArray messages=request.getJSONArray("messages");String result=messages.getJSONObject(messages.length()-1).getString("content");check(approve?result.contains("系统")&&!result.contains("未执行"):result.contains("取消"),"legacy/current multi-entry result reflects actual choice");return answer(answer);
                },()->{
                    consent(toolName,true,"当前资料");node(HandoffFixtureProvider.LAUNCHER,true);check(foreground(0,"local.ai.anywhere").contains("MainActivity"),"launcher selector remains within current Agent");
                    if(!approve){click("取消");return;}clickNode(node(HandoffFixtureProvider.LAUNCHER,true));verifyLauncherReceipt("model_"+toolName);
                });awaitAnswer(answer);if(!approve)check(receipt("status").getInt("count")==0,"cancel launch-entry selection causes zero external actions");
            }finally{check(receipt("restore_launch_alias").getInt("launch_alias_state")==original,"model launcher alias restored");}
        }
    }
    private void multiLaunchNative()throws Exception{
        stage="native_multiple_launch";receipt("begin");int original=receipt("status").getInt("launch_alias_state");receipt("enable_launch_alias");
        try{
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("手机应用");AccessibilityNodeInfo search=node("按应用名称或包名查找",false);Bundle query=new Bundle();query.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,PACKAGE);check(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,query),"native multi launcher filter");click("选择应用："+LABEL+"，"+PACKAGE+"，"+currentRow.getString("profile_label"));click("打开应用");node("选择应用入口",false);node(HandoffFixtureProvider.LAUNCHER,true);click("取消");check(receipt("status").getInt("count")==0,"native multi launcher cancellation has no handoff");
            click("打开应用");click("选择应用入口："+LABEL+"，"+PACKAGE+"/"+HandoffFixtureProvider.LAUNCHER);node("打开此应用",false);check(receipt("status").getInt("count")==0,"native launcher selection waits for final confirmation");click("打开此应用");verifyLauncherReceipt("native");
        }finally{check(receipt("restore_launch_alias").getInt("launch_alias_state")==original,"native launcher alias restored");}
    }
    private void verifyLauncherReceipt(String source)throws Exception{
        awaitText("实际用户：UserHandle{0}",PACKAGE);Bundle actual=receipt("status");check(actual.getInt("count")==1&&Intent.ACTION_MAIN.equals(actual.getString("action"))&&actual.getString("text").isEmpty(),"actual chosen launcher opens once without share content");check((PACKAGE+"/"+HandoffFixtureProvider.LAUNCHER).equals(actual.getString("component")),"exact chosen launch alias");report.putString(source+"_multiple_launch_owner",foreground(0,PACKAGE));LocalAgentCalendarSmoke.click(this,"返回 AI Anywhere");awaitText(null,"local.ai.anywhere");
    }
    private void nativeEntry()throws Exception{
        stage="native_work_profile_entry";int before=requests.get();onMain(()->method(chat,"newChat").invoke(chat));
        LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("手机应用");AccessibilityNodeInfo toggle=node("包含工作资料",false);check(!toggle.isChecked(),"native search defaults to current profile only");
        AccessibilityNodeInfo search=node("按应用名称或包名查找",false);Bundle text=new Bundle();text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,PACKAGE);check(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"native package filter entered");
        node("选择应用："+LABEL+"，"+PACKAGE+"，"+currentRow.getString("profile_label"),false);check(find(getUiAutomation().getRootInActiveWindow(),"选择应用："+LABEL+"，"+PACKAGE+"，"+workRow.getString("profile_label"),false)==null,"work copy absent until explicit checkbox");
        click("选择应用："+LABEL+"，"+PACKAGE+"，"+currentRow.getString("profile_label"));click("查看应用状态");node("qa-profile-1",true);node("目标 Android SDK：35",true);click("关闭");click("返回应用列表");
        click("包含工作资料");click("选择应用："+LABEL+"，"+PACKAGE+"，"+workRow.getString("profile_label"));
        check(find(getUiAutomation().getRootInActiveWindow(),"分享文字到此应用",false)==null,"work native menu offers no cross-profile share");click("查看应用状态");node("未提供版本号",true);check(find(getUiAutomation().getRootInActiveWindow(),"qa-profile-1",true)==null,"native work status does not display personal version");click("关闭");click("应用详情");node(PACKAGE,true);click("打开系统应用详情");awaitText(LABEL,"com.android.settings");report.putString("native_details_work",foreground(profile,"com.android.settings"));LocalAgentCalendarSmoke.click(this,"Navigate up","向上导航");awaitText(null,"local.ai.anywhere");
        onMain(()->{method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText("/应用 --含工作 "+PACKAGE);((View)field(chat,"send")).performClick();});
        long until=SystemClock.elapsedRealtime()+10000;boolean found=false;while(SystemClock.elapsedRealtime()<until){String saved=field(chat,"transcript").toString();if(saved.contains(workRow.getString("profile_label"))&&saved.contains(currentRow.getString("profile_label"))&&saved.contains(PACKAGE)){found=true;break;}SystemClock.sleep(70);}check(found,"explicit offline command displays both labeled copies");
        onMain(()->{String id=(String)field(chat,"sessionId");SharedPreferences store=(SharedPreferences)field(chat,"store");check(!new JSONObject(store.getString("chat:"+id,"{}")).getJSONArray("history").toString().contains(PACKAGE),"offline work app inventory stays out of model history");});
        onMain(()->{method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText("/应用状态 local.ai.anywhere");((View)field(chat,"send")).performClick();});
        String version=activity.getPackageManager().getPackageInfo("local.ai.anywhere",0).versionName;int sdk=activity.getApplicationInfo().targetSdkVersion;until=SystemClock.elapsedRealtime()+10000;found=false;
        while(SystemClock.elapsedRealtime()<until){String saved=field(chat,"transcript").toString();if(saved.contains("目标 Android SDK："+sdk)&&saved.contains(version)&&saved.contains("local.ai.anywhere")){found=true;break;}SystemClock.sleep(70);}check(found&&version!=null&&!version.isEmpty(),"offline app status reads actual installed version and target SDK");
        onMain(()->{String id=(String)field(chat,"sessionId");SharedPreferences store=(SharedPreferences)field(chat,"store");check(!new JSONObject(store.getString("chat:"+id,"{}")).getJSONArray("history").toString().contains("local.ai.anywhere"),"offline status package stays out of model history");});
        check(before==requests.get()&&method(credentials,"load").invoke(credentials)==null,"native and offline work query require no configured model");
    }
    private interface Response{JSONObject reply(int round,JSONObject request)throws Exception;}private interface MainWork{void run()throws Exception;}
    private void withModel(int rounds,String question,Response response,MainWork interaction)throws Exception{
        try(ServerSocket server=tls.getServerSocketFactory().createServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){server.setSoTimeout(25000);
            Class<?> config=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");Constructor<?> constructor=config.getDeclaredConstructor(String.class,String.class,String.class);constructor.setAccessible(true);method(credentials,"save",config).invoke(credentials,constructor.newInstance("https://127.0.0.1:"+server.getLocalPort(),"qa-work-profile",KEY));
            AtomicReference<Throwable> failure=new AtomicReference<>();Thread responder=new Thread(()->{try{for(int i=0;i<rounds;i++){final int round=i;ChatModelFixture.exchange(server,KEY,request->{requests.incrementAndGet();return response.reply(round,request);});}}catch(Throwable error){failure.set(error);}},"profile-https-fixture");responder.setDaemon(true);responder.start();
            onMain(()->{method(chat,"open").invoke(chat);method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText(question);check(((View)field(chat,"send")).performClick(),"normal chat send");});
            try{interaction.run();}catch(Exception interactionFailure){if(failure.get()!=null)throw new IllegalStateException("controlled HTTPS responder failed before UI interaction",failure.get());AtomicReference<String> terminal=new AtomicReference<>("");onMain(()->{JSONArray rows=(JSONArray)field(chat,"transcript");if(rows.length()>0){String text=rows.getJSONObject(rows.length()-1).optString("text");terminal.set(text.substring(0,Math.min(600,text.length())));}});throw new IllegalStateException("QA interaction failed; synthetic terminal="+terminal.get(),interactionFailure);}
            responder.join(30000);if(failure.get()!=null)throw new IllegalStateException("controlled HTTPS fixture",failure.get());check(!responder.isAlive(),"model round trips completed");
        }
    }
    private void consent(String expected,boolean allow,String...texts)throws Exception{long until=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<until){AtomicReference<AlertDialog> found=new AtomicReference<>();onMain(()->{Object pending=field(tools,"pending");if(pending!=null){Object dialog=field(pending,"dialog");if(dialog instanceof AlertDialog&&((AlertDialog)dialog).isShowing()){check(expected.equals(field(pending,"name")),"correct tool confirmation, no duplicate discovery prompt");TextView message=((AlertDialog)dialog).findViewById(android.R.id.message);String detail=message==null?"":message.getText().toString();for(String text:texts)check(detail.contains(text),"confirmation includes "+text);found.set((AlertDialog)dialog);}}});if(found.get()!=null){onMain(()->check(found.get().getButton(allow?AlertDialog.BUTTON_POSITIVE:AlertDialog.BUTTON_NEGATIVE).performClick(),"actual confirmation action"));return;}SystemClock.sleep(60);}throw new IllegalStateException("missing confirmation "+expected);}
    private void awaitAnswer(String answer)throws Exception{long until=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<until){AtomicReference<Boolean> done=new AtomicReference<>(false);onMain(()->{JSONArray rows=(JSONArray)field(chat,"transcript");done.set(!(Boolean)field(chat,"running")&&rows.length()>0&&answer.equals(rows.getJSONObject(rows.length()-1).optString("text")));});if(done.get()){check(true,"final response visible in originating chat");return;}SystemClock.sleep(60);}throw new IllegalStateException("missing final answer");}
    private String foreground(int user,String expected)throws Exception{try(ParcelFileDescriptor descriptor=getUiAutomation().executeShellCommand("dumpsys activity activities");InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(descriptor)){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int size;while((size=input.read(buffer))>=0)bytes.write(buffer,0,size);for(String line:bytes.toString("UTF-8").split("\n"))if(line.contains("mResumedActivity")&&line.contains("u"+user+" ")&&line.contains(expected+"/")){check(true,"actual foreground user/package");return line.trim();}}throw new IllegalStateException("wrong foreground user/package "+user+" "+expected);}
    private void awaitText(String text,String expected){long until=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();if(root!=null&&expected.contentEquals(root.getPackageName())&&(text==null||find(root,text,true)!=null)){check(true,"actual foreground UI "+expected);return;}SystemClock.sleep(70);}throw new IllegalStateException("missing foreground "+expected+" "+text);}
    private void click(String label){lastAction=label;long until=SystemClock.elapsedRealtime()+10000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo target=find(getUiAutomation().getRootInActiveWindow(),label,false);while(target!=null){if(target.isClickable()&&target.isEnabled()&&target.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;target=target.getParent();}SystemClock.sleep(70);}throw new IllegalStateException("not clickable UI "+label);}
    private void clickNode(AccessibilityNodeInfo node){while(node!=null){if(node.isClickable()&&node.isEnabled()&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;node=node.getParent();}throw new IllegalStateException("not clickable UI node");}
    private AccessibilityNodeInfo node(String label,boolean contains){long until=SystemClock.elapsedRealtime()+10000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo node=find(getUiAutomation().getRootInActiveWindow(),label,contains);if(node!=null)return node;SystemClock.sleep(70);}throw new IllegalStateException("missing UI "+label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String label,boolean contains){if(node==null)return null;for(CharSequence value:new CharSequence[]{node.getText(),node.getContentDescription()})if(value!=null&&(contains?value.toString().contains(label):value.toString().equals(label)))return node;for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo found=find(node.getChild(i),label,contains);if(found!=null)return found;}return null;}
    private Bundle receipt(String method){return getTargetContext().getContentResolver().call(HandoffFixtureProvider.URI,method,nonce,null);}
    private static JSONObject query()throws Exception{return new JSONObject().put("query",PACKAGE).put("page","1");}
    private static JSONObject target(JSONObject row,boolean component)throws Exception{JSONObject result=new JSONObject().put("package",PACKAGE).put("profile",row.getString("profile"));if(component)result.put("component",row.getJSONArray("activities").getJSONObject(0).getString("component"));return result;}
    private static JSONObject tool(int round,String name,JSONObject args)throws Exception{return answer("").put("tool_calls",new JSONArray().put(new JSONObject().put("id","profile"+round).put("type","function").put("function",new JSONObject().put("name",name).put("arguments",args.toString()))));}
    private static JSONObject answer(String text)throws Exception{return new JSONObject().put("role","assistant").put("content",text);}
    private void onMain(MainWork work)throws Exception{AtomicReference<Exception> error=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Exception failure){error.set(failure);}});if(error.get()!=null)throw error.get();}
    private static Object field(Object object,String name)throws Exception{Field field=object.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(object);}
    private static Method method(Object object,String name,Class<?>...types)throws Exception{Method method=object.getClass().getDeclaredMethod(name,types);method.setAccessible(true);return method;}
    private void check(boolean value,String message){checks.incrementAndGet();if(!value)throw new IllegalStateException(message);}
}
