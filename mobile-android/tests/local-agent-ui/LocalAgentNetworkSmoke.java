package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native settings and actual app-visible network observations; synthetic loopback model only. */
public final class LocalAgentNetworkSmoke extends Instrumentation {
    private static final String KEY="network-loopback-fixture-only", DRAFT="网络复查后仍保留的未发送草稿";
    private static final String ABSENT="本应用没有可见的默认网络，或默认网络被系统阻止",UNCHANGED="可观察的网络状态未变化";
    private enum Scenario {READ,CANCEL_PANEL,PANEL,PANEL_MODEL_FAILURE,LEAVE_PANEL,PANEL_CHANGED}
    private final AtomicInteger assertions=new AtomicInteger(),requests=new AtomicInteger();
    private String mode="all",stage="guard";private Boolean expectedDefault;
    private Activity activity;private Object chat,tools,credentials;private SSLContext tls;
    private boolean originalFull;
    @Override public void onCreate(Bundle args){super.onCreate(args);if(args!=null){mode=args.getString("network","all");if(args.containsKey("expectedDefault"))expectedDefault=Boolean.valueOf(args.getString("expectedDefault"));}start();}
    @Override public void onStart(){Bundle report=new Bundle();SSLSocketFactory original=HttpsURLConnection.getDefaultSSLSocketFactory();boolean configured=false;
        try{
            LocalAgentCalendarSmoke.guard(this);
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat=field(activity,"localAgentUi");tools=field(chat,"tools");credentials=field(chat,"credentials");
            check(!(Boolean)field(activity,"ready")&&((String)field(activity,"server")).isEmpty()&&method(credentials,"load").invoke(credentials)==null,"owned test target has no account or real model");
            check(activity.checkSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE)==android.content.pm.PackageManager.PERMISSION_GRANTED
                    &&activity.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED
                    &&activity.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE)!=android.content.pm.PackageManager.PERMISSION_GRANTED,"network facts work with ordinary network-state permission, without location or phone-state grants");
            originalFull=(Boolean)method(activity,"showFullProcess").invoke(activity);
            if(expectedDefault!=null)waitDefault(expectedDefault);
            report.putBoolean("baseline_default_network",hasDefault());
            stage="offline_chat_query";offlineQuery();
            if("all".equals(mode)){
                stage="native_settings_return_and_recheck";nativeSettings(report);
                tls=ChatModelFixture.tls(getContext());HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());configured=true;
                for(Scenario scenario:new Scenario[]{Scenario.READ,Scenario.CANCEL_PANEL,Scenario.PANEL,Scenario.PANEL_MODEL_FAILURE,Scenario.LEAVE_PANEL})model(scenario,report);
                report.putBoolean("native_panel_return_and_recheck",true);report.putBoolean("cancel_no_settings_handoff",true);
                report.putBoolean("model_read_and_settings_continue",true);report.putBoolean("abandoned_chat_no_delivery",true);
            }else if("panel_change".equals(mode)){
                check(hasDefault(),"settings-change fixture starts with an actual default network");
                tls=ChatModelFixture.tls(getContext());HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());configured=true;model(Scenario.PANEL_CHANGED,report);
                report.putBoolean("real_settings_before_after_change",true);
            }else check("offline".equals(mode)||"restored".equals(mode),"known fixed instrumentation mode");
            report.putBoolean("actual_default_network",hasDefault());report.putBoolean("offline_query_and_history_isolation",true);
            report.putBoolean("ordinary_network_permission_only",true);report.putBoolean("ok",true);
        }catch(Throwable error){report.putBoolean("ok",false);report.putString("stage",stage);for(int i=0;error!=null&&i<5;i++,error=error.getCause())report.putString("error_"+i,error.toString());}
        finally{HttpsURLConnection.setDefaultSSLSocketFactory(original);try{if(configured){method(credentials,"clear").invoke(credentials);report.putBoolean("fixture_credentials_cleared",method(credentials,"load").invoke(credentials)==null);}}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup_error",error.toString());}}
        report.putString("network",mode);report.putInt("assertions",assertions.get());report.putInt("https_requests",requests.get());finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void offlineQuery()throws Exception{
        onMain(()->{method(chat,"open").invoke(chat);method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText("/手机 网络");check(((View)field(chat,"send")).performClick(),"actual composer submits exact offline network command");});
        waitFor(()->!((Boolean)field(chat,"running"))&&((JSONArray)field(chat,"transcript")).length()>=2,"offline query finishes without a configured model");
        String visible=field(chat,"transcript").toString(),history=field(chat,"history").toString();
        checkFacts(lastText());check(requests.get()==0&&method(credentials,"load").invoke(credentials)==null,"offline command makes no model request");
        check(!history.contains("本机网络采样")&&!history.contains("/手机 网络"),"offline query and actual network report remain outside future model history");
        check(visible.contains("/手机 网络"),"visible transcript keeps original local query");
        node("网络检查与设置",false);
        onMain(()->{String id=(String)field(chat,"sessionId");method(chat,"close").invoke(chat);method(chat,"open").invoke(chat);check(id.equals(field(chat,"sessionId"))&&visible.equals(field(chat,"transcript").toString()),"local query survives reopening same chat");});
        if(!hasDefault())check(lastText().contains(ABSENT),"no-default-network explanation is scoped to this app, not an unsupported whole-device claim");
    }
    private void nativeSettings(Bundle report)throws Exception{
        onMain(()->((EditText)field(chat,"input")).setText(DRAFT));String session=(String)field(chat,"sessionId"),history=field(chat,"history").toString();
        LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("网络检查");Object networkUi=field(chat,"networkUi");waitSample(networkUi);
        String before=field(chat,"transcript").toString();checkFacts(((TextView)field(networkUi,"body")).getText().toString());
        click("关闭");check(before.equals(field(chat,"transcript").toString()),"closing initial read-only sheet does not create a chat result or external handoff");
        click("网络检查与设置");waitSample(networkUi);click("打开系统网络设置");report.putString("native_panel_package",waitSystem());
        backToApp();waitFor(()->!before.equals(field(chat,"transcript").toString()),"system-panel return creates one local comparison receipt");waitSample(networkUi);
        String comparison=((TextView)field(networkUi,"changes")).getText().toString();check(comparison.contains(UNCHANGED),"unchanged system settings are not called repaired");
        check(session.equals(field(chat,"sessionId"))&&history.equals(field(chat,"history").toString())&&DRAFT.contentEquals(((EditText)field(chat,"input")).getText()),"native settings return preserves session, model history and composer draft");
        int rows=((JSONArray)field(chat,"transcript")).length();click("重新检查");waitFor(()->((JSONArray)field(chat,"transcript")).length()>rows,"manual recheck emits a new local receipt");waitSample(networkUi);click("关闭");
        check(history.equals(field(chat,"history").toString())&&DRAFT.contentEquals(((EditText)field(chat,"input")).getText()),"explicit recheck never edits model history or draft");
        LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("summary · 摘要");
        onMain(()->check(rendered((View)field(chat,"rows")).contains("网络检查"),"network receipts remain visible in summary mode"));
        if(originalFull){LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("full · 完整过程");}
        check(requests.get()==0,"native inspection and settings make zero model requests");
    }
    private void model(Scenario scenario,Bundle report)throws Exception{
        stage="model_"+scenario.name().toLowerCase();String question="隔离网络验收 "+scenario+"，按给定步骤读当前网络或打开系统网络面板。";
        String answer=scenario==Scenario.CANCEL_PANEL?"已取消打开系统设置，本次没有改网络。":"根据本次实际读数继续；未声称已修复或已验证模型端点。";
        try(ServerSocket server=tls.getServerSocketFactory().createServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
            server.setSoTimeout(18000);Class<?> type=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");Constructor<?> constructor=type.getDeclaredConstructor(String.class,String.class,String.class);constructor.setAccessible(true);
            method(credentials,"save",type).invoke(credentials,constructor.newInstance("https://127.0.0.1:"+server.getLocalPort(),"qa-network",KEY));
            AtomicReference<Throwable> failure=new AtomicReference<>();AtomicInteger observed=new AtomicInteger();
            Thread responder=new Thread(()->{try{
                ChatModelFixture.exchange(server,KEY,request->{observed.incrementAndGet();requests.incrementAndGet();JSONArray messages=request.getJSONArray("messages");check(question.equals(messages.getJSONObject(messages.length()-1).getString("content")),"model starts from actual chat question");
                    check(request.getJSONArray("tools").toString().contains("read_device_status"),"normal model exposes device status tool");return tool(scenario==Scenario.READ?"read_device_status":"open_phone_screen",new JSONObject().put(scenario==Scenario.READ?"topic":"screen","network"));});
                if(scenario==Scenario.LEAVE_PANEL){server.setSoTimeout(4500);try{ChatModelFixture.exchange(server,KEY,request->{observed.incrementAndGet();requests.incrementAndGet();throw new IllegalStateException("abandoned chat unexpectedly posted another model request");});throw new IllegalStateException("abandoned request unexpectedly completed");}catch(SocketTimeoutException expected){return;}}
                ChatModelFixture.exchange(server,KEY,request->{observed.incrementAndGet();requests.incrementAndGet();JSONArray messages=request.getJSONArray("messages");JSONObject result=messages.getJSONObject(messages.length()-1);check("tool".equals(result.getString("role"))&&"network-observation".equals(result.getString("tool_call_id")),"one matching result continues same model tool round");String text=result.getString("content");
                    if(scenario==Scenario.CANCEL_PANEL){check(text.contains("取消"),"declined settings action returns cancellation");check(!text.contains("回到对话后"),"cancelled settings action invents no after sample");}
                    else if(scenario==Scenario.READ)checkFacts(text);
                    else{check(occurrences(text,"打开设置前")==1&&occurrences(text,"回到对话后")==1&&occurrences(text,"前后变化")==1,"returned settings result contains one before/after pair");
                        if(scenario==Scenario.PANEL_CHANGED){String before=text.substring(text.indexOf("打开设置前"),text.indexOf("回到对话后")),after=text.substring(text.indexOf("回到对话后"));check(before.contains("默认网络：存在")&&!before.contains(ABSENT)&&after.contains(ABSENT),"same actual settings return carries online before and no-default after");check(!text.contains(UNCHANGED)&&text.contains("→"),"actual network loss appears in before/after comparison");checkFacts(after);}
                        else check(text.contains(UNCHANGED),"model sees an unchanged observation, not a repair claim");checkPrivate(text);}
                    if(scenario==Scenario.PANEL_MODEL_FAILURE)throw new java.io.IOException("qa-intentional-close-after-tool-receipt");
                    return new JSONObject().put("role","assistant").put("content",answer);});
            }catch(Throwable error){if(!(scenario==Scenario.PANEL_MODEL_FAILURE&&observed.get()==2&&"qa-intentional-close-after-tool-receipt".equals(error.getMessage())))failure.set(error);}},"network-model-fixture");responder.setDaemon(true);responder.start();
            try{
            onMain(()->{method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText(question);check(((View)field(chat,"send")).performClick(),"normal chat send launches synthetic model");((EditText)field(chat,"input")).setText(DRAFT);});
            String originalSession=(String)field(chat,"sessionId");
            if(scenario!=Scenario.READ){consent(scenario!=Scenario.CANCEL_PANEL);if(scenario!=Scenario.CANCEL_PANEL){report.putString("model_panel_package",waitSystem());
                if(scenario==Scenario.LEAVE_PANEL){onMain(()->method(chat,"close").invoke(chat));backToApp();onMain(()->{method(chat,"open").invoke(chat);method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText(DRAFT);});}
                else{if(scenario==Scenario.PANEL_CHANGED){Bundle ready=new Bundle();ready.putBoolean("network_panel_ready",true);sendStatus(1,ready);waitDefault(false);}backToApp();}}}
            responder.join(22000);if(failure.get()!=null)throw new IllegalStateException("network HTTPS fixture",failure.get());check(!responder.isAlive(),"expected model HTTP exchanges finish");
            if(scenario==Scenario.LEAVE_PANEL){check(observed.get()==1&&!originalSession.equals(field(chat,"sessionId")),"leaving owner chat prevents second model request");check(!field(chat,"history").toString().contains(question)&&DRAFT.contentEquals(((EditText)field(chat,"input")).getText()),"late settings return cannot write to replacement chat or overwrite its draft");}
            else if(scenario==Scenario.PANEL_MODEL_FAILURE){
                waitFor(()->!(Boolean)field(chat,"running")&&hasRole("error"),"intentional model transport failure is shown");
                check(observed.get()==2&&originalSession.equals(field(chat,"sessionId"))&&hasRole("network"),"local network receipt survives failed next model POST in its original chat");
                check(DRAFT.contentEquals(((EditText)field(chat,"input")).getText()),"failed model continuation preserves unsent draft");
                LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("summary · 摘要");node("网络检查与设置",false);
                onMain(()->check(rendered((View)field(chat,"rows")).contains("前后变化"),"summary preserves before/after facts even when model continuation fails"));
                click("网络检查与设置");waitSample(field(chat,"networkUi"));click("关闭");
                if(originalFull){LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("full · 完整过程");}
                report.putBoolean("local_comparison_survives_model_transport_failure",true);
            }else{waitFor(()->!(Boolean)field(chat,"running")&&answer.equals(lastText()),"actual model continuation appears in original chat");check(observed.get()==2&&originalSession.equals(field(chat,"sessionId")),"one read or settings result creates exactly one continuation");check(DRAFT.contentEquals(((EditText)field(chat,"input")).getText()),"model settings/read continuation preserves independent composer draft");}
            if(scenario==Scenario.PANEL){
                String history=field(chat,"history").toString();
                for(boolean full:new boolean[]{true,false}){LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click(full?"full · 完整过程":"summary · 摘要");onMain(()->check(occurrences(rendered((View)field(chat,"rows")),"打开设置前")==1,"full/summary render same actual comparison only once"));}
                if(originalFull){LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("full · 完整过程");}
                check(history.equals(field(chat,"history").toString())&&DRAFT.contentEquals(((EditText)field(chat,"input")).getText())&&observed.get()==2,"comparison visibility toggle changes neither model history, draft nor request count");
            }
            }catch(Exception error){if(failure.get()!=null)throw new IllegalStateException("network HTTPS fixture failed before UI",failure.get());throw error;}
        }
    }
    private void checkFacts(String text)throws Exception{
        check(text.contains("网络")&&text.length()>35,"actual network report is nonempty and readable");checkPrivate(text);
        ConnectivityManager manager=activity.getSystemService(ConnectivityManager.class);Network network=manager.getActiveNetwork();
        if(network==null){check(text.contains(ABSENT),"no-default wording agrees with independent ConnectivityManager observation");check(text.contains("计费状态：未获取"),"missing network capabilities remain unknown, not falsely zero");}
        else{
            NetworkCapabilities caps=manager.getNetworkCapabilities(network);check(caps!=null&&network.equals(manager.getActiveNetwork()),"independent reference network remains stable during this fixture sample");
            check(text.contains("默认网络：存在")&&!text.contains(ABSENT),"actual visible default network agrees with report");
            check(text.contains("互联网能力（INTERNET）："+yes(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))),"INTERNET flag agrees with platform capabilities");
            check(text.contains("系统联网验证（VALIDATED）："+yes(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))),"VALIDATED flag agrees with platform capabilities");
            check(text.contains("登录门户（CAPTIVE_PORTAL）："+yes(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL))),"captive portal flag agrees with platform capabilities");
            check(text.contains("按流量计费："+yes(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))),"metering comes from actual capabilities");
            if(caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))check(text.contains("移动网络"),"actual cellular transport is reported");
            if(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))check(text.contains("Wi-Fi"),"actual Wi-Fi transport is reported");
        }
        check(text.contains("不保证某个网站或模型服务可达")&&text.contains("未主动访问外部网络"),"report distinguishes system validation from endpoint reachability and no active probe");
    }
    private void checkPrivate(String text){
        check(!text.matches("(?s).*\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b.*"),"network report contains no IP address");
        check(!text.matches("(?is).*(?:SSID|BSSID|DNS|运营商|MAC)\\s*[:：=]\\s*\\S+.*"),"network report has no sensitive network identifier fields");
    }
    private boolean hasDefault(){return activity.getSystemService(ConnectivityManager.class).getActiveNetwork()!=null;}
    private static String yes(boolean value){return value?"是":"否";}
    private void waitDefault(boolean expected)throws Exception{waitFor(()->hasDefault()==expected,"app-visible default network reaches requested test state",45000);}
    private void waitSample(Object ui)throws Exception{waitFor(()->field(ui,"sampling")==null&&((TextView)field(ui,"body")).getText().length()>30,"native network sample has completed");}
    private void consent(boolean allow)throws Exception{
        AtomicReference<AlertDialog> shown=new AtomicReference<>();waitFor(()->{onMain(()->{Object pending=field(tools,"pending");if(pending!=null&&field(pending,"dialog") instanceof AlertDialog){AlertDialog dialog=(AlertDialog)field(pending,"dialog");if(dialog.isShowing()){check("open_phone_screen".equals(field(pending,"name")),"only requested screen confirmation is shown");check(((TextView)dialog.findViewById(android.R.id.message)).getText().toString().contains("返回本对话后"),"confirmation explains independent reread on return");shown.set(dialog);}}});return shown.get()!=null;},"real network settings consent");
        android.content.IntentFilter screens=new android.content.IntentFilter();screens.addAction(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY);screens.addAction(android.provider.Settings.ACTION_WIFI_SETTINGS);
        ActivityMonitor monitor=allow?null:addMonitor(screens,null,false);
        try{
            onMain(()->check(shown.get().getButton(allow?AlertDialog.BUTTON_POSITIVE:AlertDialog.BUTTON_NEGATIVE).performClick(),"actual confirmation choice"));
            if(!allow){waitFor(()->"local.ai.anywhere".equals(activePackage()),"original app window becomes active after consent dismissal");check(monitor.getHits()==0,"declining launches zero Settings activities");}
        }finally{if(monitor!=null)removeMonitor(monitor);}
    }
    private String waitSystem()throws Exception{AtomicReference<String> value=new AtomicReference<>();waitFor(()->{String name=activePackage();if("com.android.settings".equals(name)||"com.android.systemui".equals(name)){value.set(name);return true;}return false;},"actual system Internet panel becomes foreground");return value.get();}
    private void backToApp()throws Exception{check(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),"actual Android Back returns from system panel");waitFor(()->"local.ai.anywhere".equals(activePackage()),"return to requesting app after panel");waitFor(()->(Boolean)field(activity,"foreground"),"requesting Activity resumed");}
    private String activePackage(){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();return root==null||root.getPackageName()==null?"":root.getPackageName().toString();}
    private String lastText()throws Exception{JSONArray rows=(JSONArray)field(chat,"transcript");return rows.length()==0?"":rows.getJSONObject(rows.length()-1).optString("text");}
    private boolean hasRole(String role)throws Exception{JSONArray rows=(JSONArray)field(chat,"transcript");for(int i=0;i<rows.length();i++)if(role.equals(rows.getJSONObject(i).optString("role")))return true;return false;}
    private static int occurrences(String text,String value){int count=0;for(int p=0;(p=text.indexOf(value,p))>=0;p+=value.length())count++;return count;}
    private static JSONObject tool(String name,JSONObject args)throws Exception{return new JSONObject().put("role","assistant").put("content","").put("tool_calls",new JSONArray().put(new JSONObject().put("id","network-observation").put("type","function").put("function",new JSONObject().put("name",name).put("arguments",args.toString()))));}
    private void click(String label)throws Exception{long until=SystemClock.elapsedRealtime()+12000;int scrolls=0;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow(),hit=find(root,label,false);while(hit!=null){if(hit.isVisibleToUser()&&hit.isEnabled()&&hit.isClickable()&&hit.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;hit=hit.getParent();}AccessibilityNodeInfo scroll=scroll(root);if(scroll!=null&&scrolls++<5)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);SystemClock.sleep(70);}throw new IllegalStateException("missing actionable UI "+label);}
    private AccessibilityNodeInfo node(String label,boolean contains)throws Exception{AtomicReference<AccessibilityNodeInfo> value=new AtomicReference<>();waitFor(()->{value.set(find(getUiAutomation().getRootInActiveWindow(),label,contains));return value.get()!=null;},"visible "+label);return value.get();}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String label,boolean contains){if(node==null)return null;for(CharSequence text:new CharSequence[]{node.getText(),node.getContentDescription()})if(text!=null&&(contains?text.toString().contains(label):text.toString().equals(label)))return node;for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo hit=find(node.getChild(i),label,contains);if(hit!=null)return hit;}return null;}
    private static AccessibilityNodeInfo scroll(AccessibilityNodeInfo node){if(node==null)return null;if(node.isScrollable()&&"local.ai.anywhere".contentEquals(node.getPackageName()))return node;for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo hit=scroll(node.getChild(i));if(hit!=null)return hit;}return null;}
    private static String rendered(View view){StringBuilder out=new StringBuilder();if(view instanceof TextView)out.append(((TextView)view).getText()).append('\n');if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)out.append(rendered(((ViewGroup)view).getChildAt(i)));return out.toString();}
    private interface Work{void run()throws Exception;}private interface Condition{boolean get()throws Exception;}
    private void onMain(Work work)throws Exception{AtomicReference<Exception> failure=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Exception error){failure.set(error);}});if(failure.get()!=null)throw failure.get();}
    private void waitFor(Condition condition,String reason)throws Exception{waitFor(condition,reason,12000);}
    private void waitFor(Condition condition,String reason,long timeout)throws Exception{long until=SystemClock.elapsedRealtime()+timeout;while(SystemClock.elapsedRealtime()<until){if(condition.get())return;SystemClock.sleep(60);}throw new IllegalStateException(reason);}
    private static Object field(Object owner,String name)throws Exception{Field value=owner.getClass().getDeclaredField(name);value.setAccessible(true);return value.get(owner);}
    private static Method method(Object owner,String name,Class<?>...types)throws Exception{Method value=owner.getClass().getDeclaredMethod(name,types);value.setAccessible(true);return value;}
    private void check(boolean okay,String reason){assertions.incrementAndGet();if(!okay)throw new IllegalStateException(reason);}
}
