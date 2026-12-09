package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** A real Anthropic model-list GET -> native selection -> two-POST probe -> saved ordinary chat. */
public final class LocalAgentModelDiscoverySmoke extends Instrumentation {
    private static final String KEY="model-directory-isolated-key",SELECTED="qa-selected-omega",LAST="qa-page-one-last";
    private static final String QUESTION="只回复：本次聊天使用了我刚选择的模型。",ANSWER="本次聊天使用了我刚选择的模型。";
    private final AtomicInteger checks=new AtomicInteger();private String stage="guard";
    private Activity activity;private Object chat,credentials,ledger;private Dialog editor;
    private EditText name,endpoint,model,key;private Fixture fixture;
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){Bundle report=new Bundle();SSLSocketFactory original=HttpsURLConnection.getDefaultSSLSocketFactory();boolean owned=false;
        try{
            LocalAgentCalendarSmoke.guard(this);activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat=field(activity,"localAgentUi");credentials=field(chat,"credentials");ledger=field(chat,"usageLedger");
            check(!(Boolean)field(activity,"ready")&&((String)field(activity,"server")).isEmpty()&&method(credentials,"load").invoke(credentials)==null,"isolated app has no real account or model");
            SSLContext tls=ChatModelFixture.tls(getContext());HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());fixture=new Fixture(tls);fixture.start();
            Class<?> config=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");Constructor<?> constructor=config.getDeclaredConstructor(String.class,String.class,String.class);constructor.setAccessible(true);
            method(credentials,"save",config).invoke(credentials,constructor.newInstance("https://old-model-fixture.invalid","qa-manual-old",KEY));owned=true;
            onMain(()->{method(chat,"open").invoke(chat);method(chat,"newChat").invoke(chat);((EditText)field(chat,"input")).setText("尚未发送的原草稿");});
            String history=field(chat,"history").toString(),transcript=field(chat,"transcript").toString(),oldSaved=preferences();Object old=method(credentials,"load").invoke(credentials);String oldId=(String)field(old,"profileId");
            long[] baseline=usage();
            stage="cancel_pending_directory_and_duplicate_launch";openEditor();configure("qa-manual-kept");
            onMain(()->{View fetch=clickable(view(editor.getWindow().getDecorView(),"从服务获取模型"));check(fetch!=null&&fetch.performClick(),"native model-list entry opens");fetch.performClick();});
            check(fixture.firstGet.await(10,TimeUnit.SECONDS),"actual directory GET arrived before cancellation");node("选择模型",false);backFromDirectory();fixture.releaseFirst.countDown();waitUntil(()->fixture.completedGets.get()>=1,"cancelled GET finishes or disconnects");
            onMain(()->{check("qa-manual-kept".contentEquals(model.getText())&&"QA 手写配置名".contentEquals(name.getText()),"catalog close preserves manually entered model and profile name");});
            check(fixture.gets.get()==1,"rapid duplicate directory activation sends exactly one GET");check(oldSaved.equals(preferences()),"cancelled directory writes no saved credentials");check(usage()[0]==baseline[0],"directory GET is not a chat model request in usage ledger");

            stage="paged_search_selection_without_save";onMain(()->model.setText(""));openDirectory();selectFromPages();
            onMain(()->check(SELECTED.contentEquals(model.getText())&&"QA 手写配置名".contentEquals(name.getText()),"choosing model only fills ID and preserves explicit configuration name"));
            check(oldSaved.equals(preferences()),"choosing model does not save or activate edited values");clickEditor("取消");
            check("qa-manual-old".equals(field(method(credentials,"load").invoke(credentials),"model"))&&oldSaved.equals(preferences()),"cancel editor leaves previous model and encrypted configuration unchanged");

            stage="selected_model_probe_and_usage";openEditor();configure("typed-before-selection");openDirectory();selectFromPages();
            onMain(()->{View probe=clickable(view(editor.getWindow().getDecorView(),"测试模型"));check(probe!=null&&probe.performClick(),"explicit model probe activated");probe.performClick();});
            node("模型可用：已验证文字回复和工具调用往返。",true);fixture.assertHealthy();
            check(fixture.posts.get()==2,"duplicate probe click still produces exactly one two-request tool round trip");
            check(oldSaved.equals(preferences())&&oldId.equals(field(method(credentials,"load").invoke(credentials),"profileId")),"successful probe does not save or replace existing configuration");
            check(history.equals(field(chat,"history").toString())&&transcript.equals(field(chat,"transcript").toString()),"probe does not write ordinary conversation history");
            check("尚未发送的原草稿".contentEquals(((EditText)field(chat,"input")).getText()),"probe leaves original unsent chat draft intact");
            long[] probed=usage();check(probed[0]==baseline[0]+2&&probed[1]==baseline[1]+18&&probed[2]==baseline[2]+5,"only actual probe POST usage is added; model-list GETs add none");

            stage="explicit_save_then_real_chat";clickEditor("保存模型");Object saved=method(credentials,"load").invoke(credentials);
            check(SELECTED.equals(field(saved,"model"))&&"ANTHROPIC".equals(field(saved,"provider").toString())&&oldId.equals(field(saved,"profileId")),"explicit Save updates the selected model in original named profile");
            onMain(()->{((EditText)field(chat,"input")).setText(QUESTION);check(((View)field(chat,"send")).performClick(),"normal chat composer sends with saved selection");});
            waitUntil(()->{JSONArray rows=(JSONArray)field(chat,"transcript");return !(Boolean)field(chat,"running")&&rows.length()>0&&ANSWER.equals(rows.getJSONObject(rows.length()-1).optString("text"));},"actual model response committed in normal chat");
            fixture.assertHealthy();check(fixture.gets.get()==5&&fixture.posts.get()==3,"expected directory, probe and chat network counts");
            long[] complete=usage();check(complete[0]==baseline[0]+3&&complete[1]==baseline[1]+23&&complete[2]==baseline[2]+9,"normal chat contributes its own actual usage once");
            String completedHistory=field(chat,"history").toString();check(completedHistory.contains(QUESTION)&&completedHistory.contains(ANSWER)&&!completedHistory.contains("check_model_connection")&&!completedHistory.contains("AIA-PROBE-"),"probe protocol never enters the real chat history");
            report.putBoolean("cancel_no_save_and_manual_name_preserved",true);report.putBoolean("pagination_search_and_duplicates",true);report.putBoolean("late_cancelled_results_ignored",true);report.putBoolean("probe_tool_round_trip",true);report.putBoolean("probe_usage_distinct_from_directory",true);report.putBoolean("selected_model_used_in_real_chat",true);report.putBoolean("ok",true);
        }catch(Throwable failure){report.putBoolean("ok",false);report.putString("stage",stage);Throwable serverFailure=fixture==null?null:fixture.failure.get();if(serverFailure!=null)report.putString("fixture_error",serverFailure.toString());for(int i=0;failure!=null&&i<5;i++,failure=failure.getCause())report.putString("error_"+i,failure.toString());}
        finally{if(fixture!=null){fixture.close();report.putInt("directory_get_requests",fixture.gets.get());report.putInt("model_post_requests",fixture.posts.get());report.putInt("https_requests",fixture.gets.get()+fixture.posts.get());}HttpsURLConnection.setDefaultSSLSocketFactory(original);try{if(owned){method(credentials,"clear").invoke(credentials);report.putBoolean("fixture_credentials_cleared",method(credentials,"load").invoke(credentials)==null);}}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup_error",error.toString());}}
        report.putInt("assertions",checks.get());finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void openEditor()throws Exception{onMain(()->{method(chat,"openModelSettings").invoke(chat);java.util.List<?> sheets=(java.util.List<?>)field(chat,"sheets");editor=(Dialog)field(sheets.get(sheets.size()-1),"dialog");View root=editor.getWindow().getDecorView();name=(EditText)view(root,"模型配置名称");endpoint=(EditText)view(root,"模型服务地址");model=(EditText)view(root,"模型 ID");key=(EditText)view(root,"模型 API Key");check(name!=null&&endpoint!=null&&model!=null&&key!=null,"actual named editor controls available");});}
    private void configure(String manual)throws Exception{onMain(()->{View provider=view(editor.getWindow().getDecorView(),"Anthropic 原生");check(provider instanceof android.widget.RadioButton,"native Anthropic protocol control");provider.performClick();check(((android.widget.RadioButton)provider).isChecked(),"native Anthropic protocol selected");name.setText("QA 手写配置名");endpoint.setText("https://127.0.0.1:"+fixture.server.getLocalPort()+"/v1/messages");model.setText(manual);key.setText(KEY);});}
    private void openDirectory()throws Exception{clickEditor("从服务获取模型");node("选择模型",false);}
    private void selectFromPages()throws Exception{
        node("选择模型：qa-first-alpha",false);int before=fixture.gets.get();onMain(()->check(countViews(latestDialog().getWindow().getDecorView(),"选择模型：")==50,"large loaded directory initially renders only fifty rows"));
        click("显示更多已加载模型");onMain(()->check(countViews(latestDialog().getWindow().getDecorView(),"选择模型：")==60,"local expand reveals the remaining loaded rows"));check(fixture.gets.get()==before,"local expand makes no HTTP request");
        setSearch("qa-z-fill-057");node("选择模型：qa-z-fill-057",false);check(fixture.gets.get()==before,"search reaches the tail of loaded catalog without networking");
        setSearch("omega");check(find(getUiAutomation().getRootInActiveWindow(),"选择模型：qa-first-alpha",false)==null,"directory search filters loaded rows locally");check(fixture.gets.get()==before,"typing directory search does not send another request");
        click("加载下一页");node("选择模型："+SELECTED,false);setSearch("qa-page-one-last");node("选择模型："+LAST,false);check(count(getUiAutomation().getRootInActiveWindow(),"选择模型："+LAST)==1,"duplicate IDs across actual pages appear once");setSearch("omega");click("选择模型："+SELECTED);
        waitUntil(()->SELECTED.contentEquals(model.getText()),"selected exact model ID returned to editor");
    }
    private void backFromDirectory()throws Exception{AtomicReference<Dialog> picker=new AtomicReference<>();onMain(()->{picker.set(latestDialog());View search=view(picker.get().getWindow().getDecorView(),"搜索已加载模型");if(search!=null){search.clearFocus();android.view.inputmethod.InputMethodManager input=activity.getSystemService(android.view.inputmethod.InputMethodManager.class);if(input!=null)input.hideSoftInputFromWindow(search.getWindowToken(),0);}});
        for(int i=0;i<2&&picker.get().isShowing();i++){try{getUiAutomation().executeAndWaitForEvent(()->check(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),"actual system Back closes model directory"),event->event.getEventType()==android.view.accessibility.AccessibilityEvent.TYPE_WINDOWS_CHANGED||event.getEventType()==android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,4000);}catch(java.util.concurrent.TimeoutException ignored){}getUiAutomation().waitForIdle(300,4000);}
        check(!picker.get().isShowing()&&editor.isShowing(),"physical Back closes only the directory, retaining original editor");
    }
    private Dialog latestDialog()throws Exception{java.util.List<?> sheets=(java.util.List<?>)field(chat,"sheets");return (Dialog)field(sheets.get(sheets.size()-1),"dialog");}
    private static int countViews(View root,String prefix){int n=root.getContentDescription()!=null&&root.getContentDescription().toString().startsWith(prefix)?1:0;if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++)n+=countViews(group.getChildAt(i),prefix);}return n;}
    private void setSearch(String value){AccessibilityNodeInfo search=node("搜索已加载模型",false);Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);check(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args),"directory search updated");}
    private void clickEditor(String label)throws Exception{onMain(()->{View target=clickable(view(editor.getWindow().getDecorView(),label));check(target!=null&&target.performClick(),"native editor action "+label);});}
    private static View clickable(View view){while(view!=null&&!view.isClickable())view=view.getParent() instanceof View?(View)view.getParent():null;return view;}
    private String preferences(){return activity.getSharedPreferences("local_agent_model",0).getAll().toString();}
    @SuppressWarnings({"rawtypes","unchecked"}) private long[] usage()throws Exception{Class range=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentUsageLedger$Range");Object all=Enum.valueOf(range,"ALL");Object report=method(ledger,"report",range).invoke(ledger,all),counts=field(report,"total");return new long[]{(Long)field(counts,"requests"),(Long)method(counts,"sum",int.class).invoke(counts,0),(Long)method(counts,"sum",int.class).invoke(counts,1)};}
    private interface Condition{boolean ready()throws Exception;}private interface MainWork{void run()throws Exception;}
    private void waitUntil(Condition condition,String why)throws Exception{long until=SystemClock.elapsedRealtime()+15000;while(SystemClock.elapsedRealtime()<until){if(fixture!=null)fixture.assertHealthy();if(condition.ready()){check(true,why);return;}SystemClock.sleep(60);}throw new IllegalStateException("timeout: "+why);}
    private void onMain(MainWork work)throws Exception{AtomicReference<Exception> error=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Exception failure){error.set(failure);}});if(error.get()!=null)throw error.get();}
    private void click(String label){long until=SystemClock.elapsedRealtime()+10000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo node=find(getUiAutomation().getRootInActiveWindow(),label,false);while(node!=null){if(node.isClickable()&&node.isEnabled()&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;node=node.getParent();}SystemClock.sleep(60);}throw new IllegalStateException("not clickable "+label);}
    private AccessibilityNodeInfo node(String label,boolean contains){long until=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo found=find(getUiAutomation().getRootInActiveWindow(),label,contains);if(found!=null)return found;SystemClock.sleep(60);}throw new IllegalStateException("missing UI "+label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label,boolean contains){if(root==null)return null;for(CharSequence text:new CharSequence[]{root.getText(),root.getContentDescription()})if(text!=null&&(contains?text.toString().contains(label):text.toString().equals(label)))return root;for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo found=find(root.getChild(i),label,contains);if(found!=null)return found;}return null;}
    private static int count(AccessibilityNodeInfo root,String description){if(root==null)return 0;int n=description.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())?1:0;for(int i=0;i<root.getChildCount();i++)n+=count(root.getChild(i),description);return n;}
    private static View view(View root,String label){if(root==null)return null;if(label.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())||root instanceof TextView&&label.contentEquals(((TextView)root).getText()))return root;if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++){View found=view(group.getChildAt(i),label);if(found!=null)return found;}}return null;}
    private static Object field(Object object,String name)throws Exception{Field value=object.getClass().getDeclaredField(name);value.setAccessible(true);return value.get(object);}
    private static Method method(Object object,String name,Class<?>...types)throws Exception{Method value=object.getClass().getDeclaredMethod(name,types);value.setAccessible(true);return value;}
    private void check(boolean value,String message){checks.incrementAndGet();if(!value)throw new IllegalStateException(message);}

    private final class Fixture implements AutoCloseable{
        final ServerSocket server;final AtomicInteger gets=new AtomicInteger(),posts=new AtomicInteger(),completedGets=new AtomicInteger();
        final AtomicReference<Throwable> failure=new AtomicReference<>();final CountDownLatch firstGet=new CountDownLatch(1),releaseFirst=new CountDownLatch(1);volatile boolean closed;Thread thread;
        Fixture(SSLContext tls)throws Exception{server=tls.getServerSocketFactory().createServerSocket(0,4,InetAddress.getByName("127.0.0.1"));server.setSoTimeout(1000);}
        void start(){thread=new Thread(()->{while(!closed){try(Socket socket=server.accept()){socket.setSoTimeout(10000);serve(socket);}catch(SocketTimeoutException idle){}catch(Throwable error){if(!closed){failure.set(error);return;}}}},"model-directory-https-fixture");thread.setDaemon(true);thread.start();}
        void serve(Socket socket)throws Exception{
            InputStream input=new BufferedInputStream(socket.getInputStream());String[] request=line(input).split(" ");check(request.length==3,"valid HTTP request line");Map<String,String> headers=new HashMap<>();for(String value;!(value=line(input)).isEmpty();){String[] pair=value.split(":",2);check(pair.length==2,"valid HTTP header");headers.put(pair[0].toLowerCase(java.util.Locale.ROOT),pair[1].trim());}
            check(KEY.equals(headers.get("x-api-key"))&&"2023-06-01".equals(headers.get("anthropic-version")),"actual Anthropic request authentication and version");
            if(request[0].equals("GET")){
                int number=gets.incrementAndGet();check(number<=5&&request[1].startsWith("/v1/models?")&&request[1].contains("limit=100"),"provider-specific model-list URL");
                if(number==1){firstGet.countDown();check(releaseFirst.await(12,TimeUnit.SECONDS),"cancelled directory request released by test");try{write(socket,new JSONObject().put("data",new JSONArray().put(new JSONObject().put("id","qa-late-result"))).put("has_more",false));}catch(IOException expectedCancelledSocket){}finally{completedGets.incrementAndGet();}return;}
                boolean next=number==3||number==5;check(request[1].contains("after_id="+LAST)==next,"actual next-page cursor used only for next page");
                JSONArray data=new JSONArray();if(next){data.put(new JSONObject().put("id",LAST).put("display_name","Repeated last model"));data.put(new JSONObject().put("id",SELECTED).put("display_name","QA Omega"));}else{data.put(new JSONObject().put("id","qa-first-alpha").put("display_name","QA Alpha"));for(int i=0;i<58;i++)data.put(new JSONObject().put("id",String.format(java.util.Locale.ROOT,"qa-z-fill-%03d",i)).put("display_name","QA filler "+i));data.put(new JSONObject().put("id",LAST).put("display_name","QA Beta"));}
                write(socket,new JSONObject().put("data",data).put("has_more",!next).put("last_id",next?SELECTED:LAST));completedGets.incrementAndGet();return;
            }
            check(request[0].equals("POST")&&request[1].equals("/v1/messages"),"real Anthropic model request route");int length=Integer.parseInt(headers.getOrDefault("content-length","-1"));check(length>0&&length<240000,"bounded actual model request body");byte[] bytes=new byte[length];new DataInputStream(input).readFully(bytes);JSONObject body=new JSONObject(new String(bytes,StandardCharsets.UTF_8));check(SELECTED.equals(body.getString("model")),"selected model ID is used by actual HTTP request");int number=posts.incrementAndGet();JSONObject response;
            if(number==1){check(body.getJSONArray("tools").length()==1&&body.getJSONArray("tools").toString().contains("check_model_connection"),"probe exposes only fixed inert challenge tool");check(!body.toString().contains(QUESTION),"independent probe is not ordinary chat");response=message(new JSONArray().put(new JSONObject().put("type","tool_use").put("id","qa-probe-call").put("name","check_model_connection").put("input",new JSONObject())),"tool_use",11,2);}
            else if(number==2){String marker="";JSONArray messages=body.getJSONArray("messages");for(int i=0;i<messages.length();i++){JSONArray blocks=messages.getJSONObject(i).optJSONArray("content");for(int j=0;blocks!=null&&j<blocks.length();j++){JSONObject block=blocks.optJSONObject(j);if(block!=null&&"tool_result".equals(block.optString("type"))){check("qa-probe-call".equals(block.getString("tool_use_id")),"probe result is correctly paired");marker=block.getString("content");}}}check(marker.matches("AIA-PROBE-[0-9a-fA-F-]{36}"),"actual unpredictable probe marker received");response=message(new JSONArray().put(new JSONObject().put("type","text").put("text",marker)),"end_turn",7,3);}
            else{check(number==3&&body.toString().contains(QUESTION)&&!body.toString().contains("AIA-PROBE-"),"saved selected model receives new real chat without private probe protocol");response=message(new JSONArray().put(new JSONObject().put("type","text").put("text",ANSWER)),"end_turn",5,4);}
            write(socket,response);
        }
        JSONObject message(JSONArray content,String reason,int input,int output)throws Exception{return new JSONObject().put("id","qa-message").put("type","message").put("role","assistant").put("model",SELECTED).put("content",content).put("stop_reason",reason).put("usage",new JSONObject().put("input_tokens",input).put("output_tokens",output));}
        void write(Socket socket,JSONObject json)throws IOException{byte[] bytes=json.toString().getBytes(StandardCharsets.UTF_8);OutputStream output=socket.getOutputStream();output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+bytes.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));output.write(bytes);output.flush();}
        String line(InputStream input)throws IOException{ByteArrayOutputStream bytes=new ByteArrayOutputStream();for(;;){int value=input.read();if(value<0)throw new EOFException();if(value=='\n')return bytes.toString("US-ASCII");if(value!='\r')bytes.write(value);if(bytes.size()>8192)throw new IOException("Oversized fixture header");}}
        void assertHealthy()throws Exception{if(failure.get()!=null)throw new Exception("HTTPS fixture failed",failure.get());}
        public void close(){closed=true;releaseFirst.countDown();try{server.close();}catch(IOException ignored){}if(thread!=null)try{thread.join(1000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}}
    }
}
