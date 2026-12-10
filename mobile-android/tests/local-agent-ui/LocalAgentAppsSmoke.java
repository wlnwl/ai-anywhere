package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Process;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Normal chat -> pinned local HTTPS -> real consent -> separate-app intent receipt. */
public final class LocalAgentAppsSmoke extends Instrumentation {
    private static final String PACKAGE=HandoffFixtureProvider.PACKAGE,LABEL=HandoffFixtureProvider.LABEL,KEY="apps-chat-fixture-only";
    private static final String DRAFT="这是一份中文分享草稿：明天下午三点讨论日程。\n第二行保留换行、标点与表情：你好，世界！📝\n仅交给测试接收器，不发送给任何人。";
    private enum Scenario{OPEN,SHARE,CANCEL_SEARCH,CANCEL_OPEN,CANCEL_SHARE,UNSUPPORTED_SHARE}
    private final AtomicInteger assertions=new AtomicInteger(),requests=new AtomicInteger();
    private String stage="emulator",nonce;
    private Activity activity;
    private Object chat,tools,credentials;
    private SSLContext tls;

    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle report=new Bundle();SSLSocketFactory original=HttpsURLConnection.getDefaultSSLSocketFactory();boolean seeded=false;
        try{
            LocalAgentCalendarSmoke.guard(this);
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat=field(activity,"localAgentUi");tools=field(chat,"tools");credentials=field(chat,"credentials");
            check(!(Boolean)field(activity,"ready")&&((String)field(activity,"server")).isEmpty()&&method(credentials,"load").invoke(credentials)==null,"isolated app must have no account or configured real model");
            tls=ChatModelFixture.tls(getContext());HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            seeded=true;
            for(Scenario scenario:Scenario.values())runScenario(scenario);
            method(credentials,"clear").invoke(credentials);seeded=false;
            offlineEntry();
            report.putBoolean("discovery_label_package_filter",true);report.putBoolean("search_consent_once_per_turn",true);
            report.putBoolean("open_real_foreground_package",true);report.putBoolean("share_exact_chinese_draft",true);
            report.putBoolean("handoff_not_message_sent",true);report.putBoolean("cancel_no_external_actions",true);
            report.putBoolean("missing_receiver_readable_result",true);
            report.putBoolean("offline_chat_command_and_native_entry",true);report.putBoolean("ok",true);
            report.putBoolean("offline_history_keyword_isolation_and_reopen",true);
            report.putBoolean("process_summary_full_no_new_request_or_action",true);
        }catch(Throwable error){report.putBoolean("ok",false);report.putString("stage",stage);for(int i=0;error!=null&&i<5;i++,error=error.getCause())report.putString("error_"+i,error.toString());}
        finally{
            HttpsURLConnection.setDefaultSSLSocketFactory(original);
            try{if(nonce!=null){Bundle clean=receipt("clear");check(clean.getInt("count")==0&&clean.getString("text","").isEmpty(),"synthetic receiver data cleared");report.putBoolean("receiver_fixture_cleared",true);}}
            catch(Exception error){report.putBoolean("ok",false);report.putString("fixture_cleanup",error.toString());}
            try{if(seeded)method(credentials,"clear").invoke(credentials);}
            catch(Exception error){report.putBoolean("ok",false);report.putString("credential_cleanup",error.toString());}
        }
        report.putInt("assertions",assertions.get());report.putInt("https_requests",requests.get());
        finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void runScenario(Scenario scenario)throws Exception{
        stage=scenario.name().toLowerCase()+"_prepare";nonce=UUID.randomUUID().toString().replace("-","");
        check(receipt("begin").getInt("count")==0,"new receiver observation starts empty");
        int rounds=scenario==Scenario.OPEN?5:scenario==Scenario.UNSUPPORTED_SHARE?2:3;
        String question="隔离验收 "+scenario+"：查找 QA 接收器，按当前提示打开应用或交接草稿。";
        String answer=scenario==Scenario.SHARE?"草稿已交给指定接收应用；尚未发送或发布。":scenario==Scenario.OPEN?"系统已接受打开指定应用的请求。"
                :scenario==Scenario.UNSUPPORTED_SHARE?"这个应用没有可用的纯文本分享接收器，本次未打开或发送。":"已取消，本次没有打开应用或交接草稿。";
        if(scenario==Scenario.UNSUPPORTED_SHARE){check(activity.getPackageManager().getLaunchIntentForPackage("com.android.deskclock")!=null,"negative fixture is an installed launchable clock");check(activity.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.android.deskclock"),0).isEmpty(),"actual installed clock has no text/plain share receiver");}
        try(ServerSocket server=tls.getServerSocketFactory().createServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
            server.setSoTimeout(25000);
            Class<?> config=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            Constructor<?> constructor=config.getDeclaredConstructor(String.class,String.class,String.class);constructor.setAccessible(true);
            method(credentials,"save",config).invoke(credentials,constructor.newInstance("https://127.0.0.1:"+server.getLocalPort(),"qa-app-discovery",KEY));
            AtomicReference<Throwable> failure=new AtomicReference<>();
            Thread responder=new Thread(()->{try{for(int i=0;i<rounds;i++){final int round=i;ChatModelFixture.exchange(server,KEY,request->{requests.incrementAndGet();return respond(scenario,round,question,answer,request);});}}catch(Throwable error){failure.set(error);}},"apps-chat-fixture");
            responder.setDaemon(true);responder.start();
            onMain(()->{method(chat,"open").invoke(chat);method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText(question);check(((View)field(chat,"send")).performClick(),"normal chat send control");});
            stage=scenario.name().toLowerCase()+"_search_consent";
            if(scenario!=Scenario.UNSUPPORTED_SHARE)consent("search_installed_apps",scenario!=Scenario.CANCEL_SEARCH,"允许本轮 Agent 查询手机应用？");
            if(scenario!=Scenario.CANCEL_SEARCH&&scenario!=Scenario.UNSUPPORTED_SHARE){
                stage=scenario.name().toLowerCase()+"_handoff_consent";
                boolean share=scenario==Scenario.SHARE||scenario==Scenario.CANCEL_SHARE;
                consent(share?"share_text_to_app":"open_app_package",scenario==Scenario.OPEN||scenario==Scenario.SHARE,
                        share?new String[]{PACKAGE,DRAFT}:new String[]{PACKAGE});
            }
            if(scenario==Scenario.OPEN||scenario==Scenario.SHARE){
                stage=scenario.name().toLowerCase()+"_actual_external_activity";
                Bundle actual=external();
                check(actual.getInt("count")==1,"exactly one external activity intent");
                check(actual.getString("component").equals(PACKAGE+"/"+HandoffFixtureActivity.class.getName()),"correct concrete receiver component");
                if(scenario==Scenario.SHARE){check(Intent.ACTION_SEND.equals(actual.getString("action"))&&"text/plain".equals(actual.getString("type")),"actual ACTION_SEND text/plain");check(DRAFT.equals(actual.getString("text")),"Chinese/multiline/emoji draft transferred exactly");}
                else check(Intent.ACTION_MAIN.equals(actual.getString("action"))&&actual.getString("text").isEmpty(),"launcher intent with no share text");
                LocalAgentCalendarSmoke.click(this,"返回 AI Anywhere");
            }
            stage=scenario.name().toLowerCase()+"_model_receipt_and_visible_answer";
            responder.join(30000);if(failure.get()!=null)throw new IllegalStateException("local HTTPS fixture",failure.get());check(!responder.isAlive(),"expected model requests completed");
            awaitAnswer(answer);
            if(scenario==Scenario.OPEN)processModes(question,answer);
            if(scenario!=Scenario.OPEN&&scenario!=Scenario.SHARE)check(receipt("status").getInt("count")==0,"cancelled discovery/open/share causes zero external intents");
            if(scenario==Scenario.UNSUPPORTED_SHARE){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();check(root!=null&&"local.ai.anywhere".contentEquals(root.getPackageName()),"missing receiver does not open another app");}
        }
    }
    private JSONObject respond(Scenario scenario,int round,String question,String answer,JSONObject request)throws Exception{
        JSONArray messages=request.getJSONArray("messages");JSONObject last=messages.getJSONObject(messages.length()-1);
        if(round==0){check(question.equals(last.optString("content")),"model starts from actual submitted question");String definitions=request.getJSONArray("tools").toString();check(definitions.contains("search_installed_apps")&&definitions.contains("open_app_package")&&definitions.contains("share_text_to_app"),"three app tools registered");}
        else check("tool".equals(last.optString("role"))&&("app"+(round-1)).equals(last.optString("tool_call_id")),"matching tool-call result reaches model");
        if(scenario==Scenario.UNSUPPORTED_SHARE){
            if(round==0)return tool(round,"share_text_to_app",new JSONObject().put("package","com.android.deskclock").put("text",DRAFT));
            String result=last.getString("content");check((result.contains("没有")||result.contains("未找到")||result.contains("无法")||result.contains("不可用"))&&!result.contains("系统已接受"),"unavailable receiver is a readable limited tool result");return answer(answer);
        }
        if(scenario==Scenario.CANCEL_SEARCH){
            if(round>0){String cancelled=last.getString("content");check(cancelled.contains("取消")||cancelled.contains("拒绝")||cancelled.contains("未授权"),"declined search stays declined");check(!cancelled.contains("\"apps\"")&&!cancelled.contains(LABEL),"cancelled discovery does not leak app inventory");}
            return round==2?answer(answer):tool(round,"search_installed_apps",new JSONObject().put("query",PACKAGE).put("page","1"));
        }
        if(round==0)return tool(round,"search_installed_apps",new JSONObject().put("query",scenario==Scenario.OPEN?"QA 接收器":PACKAGE).put("page","1"));
        if(round==1||scenario==Scenario.OPEN&&round==2){
            JSONObject found=new JSONObject(last.getString("content"));JSONArray apps=found.getJSONArray("apps");
            check(apps.length()==1&&found.getInt("total")==1&&found.getInt("page")==1&&found.isNull("next_page"),"filtered one-page discovery contains exactly the fixture app");
            check(PACKAGE.equals(apps.getJSONObject(0).getString("package"))&&LABEL.equals(apps.getJSONObject(0).getString("label")),"discovery returns real launcher label and exact package");
        }
        if(scenario==Scenario.OPEN){
            if(round==1)return tool(round,"search_installed_apps",new JSONObject().put("query",PACKAGE).put("page","1"));
            if(round==2)return tool(round,"search_installed_apps",new JSONObject().put("query","qa-not-installed-"+nonce).put("page","1"));
            if(round==3){JSONObject none=new JSONObject(last.getString("content"));check(none.getJSONArray("apps").length()==0&&none.getInt("total")==0,"unmatched search does not return the unfiltered app list");return tool(round,"open_app_package",new JSONObject().put("package",PACKAGE));}
            check(last.getString("content").contains("系统已接受")&&last.getString("content").contains("打开"),"model receives limited system-launch receipt");return answer(answer);
        }
        boolean share=scenario==Scenario.SHARE||scenario==Scenario.CANCEL_SHARE;
        if(round==1){JSONObject args=new JSONObject().put("package",PACKAGE);if(share)args.put("text",DRAFT);return tool(round,share?"share_text_to_app":"open_app_package",args);}
        String result=last.getString("content");
        if(scenario==Scenario.SHARE)check(result.contains("草稿")&&result.contains("未确认发送")&&result.contains("没有代为点击发送"),"handoff receipt never claims message sent");
        else check(result.contains("取消"),"model observes actual user cancellation");
        return answer(answer);
    }
    private static JSONObject answer(String text)throws Exception{return new JSONObject().put("role","assistant").put("content",text);}
    private static JSONObject tool(int round,String name,JSONObject args)throws Exception{return answer("").put("tool_calls",new JSONArray().put(new JSONObject().put("id","app"+round).put("type","function").put("function",new JSONObject().put("name",name).put("arguments",args.toString()))));}

    private void consent(String expected,boolean approve,String...fragments)throws Exception{
        long until=SystemClock.elapsedRealtime()+12000;
        while(SystemClock.elapsedRealtime()<until){
            AtomicReference<AlertDialog> shown=new AtomicReference<>();AtomicReference<String> name=new AtomicReference<>(),detail=new AtomicReference<>();
            onMain(()->{Object pending=field(tools,"pending");if(pending!=null){Object dialog=field(pending,"dialog");if(dialog instanceof AlertDialog&&((AlertDialog)dialog).isShowing()){shown.set((AlertDialog)dialog);name.set((String)field(pending,"name"));TextView body=((AlertDialog)dialog).findViewById(android.R.id.message);detail.set(body==null?"":body.getText().toString());}}});
            if(shown.get()!=null){check(expected.equals(name.get()),"only expected consent appears; got "+name.get());for(String fragment:fragments)check(detail.get().contains(fragment),"consent shows exact target/draft: "+fragment);onMain(()->check(shown.get().getButton(approve?AlertDialog.BUTTON_POSITIVE:AlertDialog.BUTTON_NEGATIVE).performClick(),"real consent button clicked"));return;}
            SystemClock.sleep(50);
        }
        throw new IllegalStateException("missing "+expected+" confirmation");
    }
    private Bundle external()throws Exception{
        long until=SystemClock.elapsedRealtime()+10000;
        while(SystemClock.elapsedRealtime()<until){Bundle result=receipt("status");AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
            if(result.getInt("count")>0&&result.getBoolean("foreground")&&root!=null&&PACKAGE.contentEquals(root.getPackageName())){check(result.getInt("pid")!=Process.myPid(),"receipt came from separate receiver process");return result;}SystemClock.sleep(60);}
        throw new IllegalStateException("expected external receiver never became the actual foreground package");
    }
    private void awaitAnswer(String answer)throws Exception{
        long until=SystemClock.elapsedRealtime()+10000;
        while(SystemClock.elapsedRealtime()<until){AtomicReference<Boolean> done=new AtomicReference<>(false);onMain(()->{JSONArray rows=(JSONArray)field(chat,"transcript");done.set(!(Boolean)field(chat,"running")&&rows.length()>0&&answer.equals(rows.getJSONObject(rows.length()-1).optString("text")));});if(done.get()){check(true,"visible answer committed in correct chat");return;}SystemClock.sleep(60);}
        throw new IllegalStateException("expected model answer not committed after normal return");
    }
    private void offlineEntry()throws Exception{
        stage="offline_chat_application_query";nonce=UUID.randomUUID().toString().replace("-","");receipt("begin");int before=requests.get();
        check(method(credentials,"load").invoke(credentials)==null,"offline query starts with no model config");
        onMain(()->{method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText("/应用 "+PACKAGE);check(((View)field(chat,"send")).performClick(),"offline command submitted from actual composer");});
        long until=SystemClock.elapsedRealtime()+10000;boolean found=false;
        while(SystemClock.elapsedRealtime()<until){JSONArray transcript=(JSONArray)field(chat,"transcript");if(transcript.toString().contains(LABEL)&&transcript.toString().contains(PACKAGE)){found=true;break;}SystemClock.sleep(60);}
        check(found,"offline /应用 returns label and package in chat");check(requests.get()==before&&receipt("status").getInt("count")==0,"offline query makes no model request or external activity");
        onMain(()->{
            String id=(String)field(chat,"sessionId");SharedPreferences storage=(SharedPreferences)field(chat,"store");
            JSONObject saved=new JSONObject(storage.getString("chat:"+id,"{}"));
            check(saved.getJSONArray("transcript").toString().contains(PACKAGE),"saved visible transcript preserves original offline query and result");
            check(!saved.getJSONArray("history").toString().contains(PACKAGE)&&!saved.getJSONArray("history").toString().contains(LABEL),"saved model history excludes actual package keyword and app label");
            method(chat,"close").invoke(chat);method(chat,"open").invoke(chat);
            check(id.equals(field(chat,"sessionId")),"reopen loads original offline conversation");
            check(((JSONArray)field(chat,"transcript")).toString().contains(PACKAGE)&&((JSONArray)field(chat,"transcript")).toString().contains(LABEL),"offline result survives reopening original chat");
            check(!((JSONArray)field(chat,"history")).toString().contains(PACKAGE),"reopened model history remains isolated from app query keyword");
        });
        stage="native_device_tools_app_search";LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("手机应用");setText("按应用名称或包名查找",PACKAGE);
        click("选择应用："+LABEL+"，"+PACKAGE+"，当前资料");click("打开应用");
        check(waitNode(PACKAGE,true)!=null,"native launch confirmation shows exact package");
        click("打开此应用");Bundle result=external();check(result.getInt("count")==1&&Intent.ACTION_MAIN.equals(result.getString("action")),"offline native path opens exact receiver once");
        click("返回 AI Anywhere");check(requests.get()==before&&method(credentials,"load").invoke(credentials)==null,"native app controls never required a model");
    }
    private void processModes(String question,String answer)throws Exception{
        stage="native_process_summary_full";int before=requests.get(),externalBefore=receipt("status").getInt("count");
        String draft="切换过程显示仍保留的未发送草稿";AtomicReference<String> history=new AtomicReference<>(),transcript=new AtomicReference<>();AtomicReference<Object> run=new AtomicReference<>();
        AtomicReference<Boolean> originalFull=new AtomicReference<>();
        onMain(()->{originalFull.set((Boolean)method(activity,"showFullProcess").invoke(activity));history.set(field(chat,"history").toString());transcript.set(field(chat,"transcript").toString());run.set(field(chat,"runId"));((EditText)field(chat,"input")).setText(draft);});
        JSONArray original=new JSONArray(transcript.get());boolean actualTool=false;for(int i=0;i<original.length();i++)if("tool".equals(original.getJSONObject(i).optString("role")))actualTool=true;
        check(actualTool,"fixture conversation contains actual model tool receipts");
        for(boolean full:new boolean[]{false,true}){
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click(full?"full · 完整过程":"summary · 摘要");
            onMain(()->{
                check((Boolean)method(activity,"showFullProcess").invoke(activity)==full,"same process setting changed from local Agent entry");
                String rendered=renderedText((View)field(chat,"rows"));
                check(rendered.contains(question)&&rendered.contains(answer),"user question and final answer stay rendered");
                for(int i=0;i<original.length();i++){JSONObject row=original.getJSONObject(i);String role=row.optString("role"),value=row.optString("text");if(!value.isEmpty()&&("tool".equals(role)||"event".equals(role)))check(rendered.contains(value)==full,"summary hides and full restores actual "+role+" row");}
                check(draft.equals(((EditText)field(chat,"input")).getText().toString()),"unsent composer draft survives immediate redraw");
                check(history.get().equals(field(chat,"history").toString())&&transcript.get().equals(field(chat,"transcript").toString()),"display mode does not alter stored chat content");
                check(run.get().equals(field(chat,"runId"))&&!(Boolean)field(chat,"running"),"display toggle starts no Agent run");
            });
            check(requests.get()==before&&receipt("status").getInt("count")==externalBefore,"display toggle makes no HTTP request or external app action");
        }
        if(!originalFull.get()){LocalAgentCalendarSmoke.chatOption(this, "设备工具");click("Agent 执行过程");click("summary · 摘要");}
    }
    private static String renderedText(View view){StringBuilder text=new StringBuilder();if(view instanceof TextView)text.append(((TextView)view).getText()).append('\n');if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)text.append(renderedText(group.getChildAt(i)));}return text.toString();}
    private Bundle receipt(String method){Bundle value=getTargetContext().getContentResolver().call(HandoffFixtureProvider.URI,method,nonce,null);if(value==null)throw new IllegalStateException("missing external receipt");return value;}
    private void setText(String label,String value){AccessibilityNodeInfo node=waitNode(label,false);Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args),"native search text set");}
    private void click(String label){
        long until=SystemClock.elapsedRealtime()+10000;int scrolls=0;
        while(SystemClock.elapsedRealtime()<until){
            // A debounced search replaces its rows; reacquire a node if Android rejects an obsolete one.
            AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow(),node=findNode(root,label,false);
            while(node!=null){if(node.isVisibleToUser()&&node.isClickable()&&node.isEnabled()&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;node=node.getParent();}
            AccessibilityNodeInfo scroll=findScrollable(root);if(scroll!=null&&scrolls++<4)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(90);
        }
        throw new IllegalStateException("not clickable "+label);
    }
    private AccessibilityNodeInfo waitNode(String label,boolean contains){long until=SystemClock.elapsedRealtime()+10000;int scrolls=0;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow(),node=findNode(root,label,contains);if(node!=null)return node;AccessibilityNodeInfo scroll=findScrollable(root);if(scroll!=null&&scrolls++<4)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);SystemClock.sleep(90);}throw new IllegalStateException("missing UI "+label);}
    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node,String label,boolean contains){if(node==null)return null;for(CharSequence text:new CharSequence[]{node.getText(),node.getContentDescription()})if(text!=null&&(contains?text.toString().contains(label):text.toString().equals(label)))return node;for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo found=findNode(node.getChild(i),label,contains);if(found!=null)return found;}return null;}
    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node){if(node==null)return null;if(node.isScrollable()&&"local.ai.anywhere".contentEquals(node.getPackageName()))return node;for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo found=findScrollable(node.getChild(i));if(found!=null)return found;}return null;}
    private interface MainWork{void run()throws Exception;}
    private void onMain(MainWork work)throws Exception{AtomicReference<Exception> failure=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Exception error){failure.set(error);}});if(failure.get()!=null)throw failure.get();}
    private static Method method(Object target,String name,Class<?>...types)throws Exception{Method value=target.getClass().getDeclaredMethod(name,types);value.setAccessible(true);return value;}
    private static Object field(Object target,String name)throws Exception{Field value=target.getClass().getDeclaredField(name);value.setAccessible(true);return value.get(target);}
    private void check(boolean value,String why){assertions.incrementAndGet();if(!value)throw new IllegalStateException(why);}
}
