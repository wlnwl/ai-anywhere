package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real native send/search controls, real Android Keystore and pinned loopback HTTPS; no external service. */
public final class LocalAgentContextSmoke extends Instrumentation {
    private static final String KEY="isolated-context-fixture-only", ANSWER="QA 已使用压缩上下文及真实时钟完成回答。";
    private static final String QUESTION="QA 新问题：保留原始目标与工具配对，读取当前时钟，然后回复已完成。";
    private static final String[] TITLES={"QA 茶饮偏好","QA 城市资料","QA 周末计划"};
    private static final String[] BODIES={"BodyNeedle-Mint：QA 只饮薄荷茶。","BodyNeedle-Harbor：QA 虚构居住海港城。","BodyNeedle-Hill：QA 周末徒步。"};
    private static final String[] TAGS={"QA_Tag_Mint","QA_Tag_Harbor","QA_Tag_Hill"};
    private final AtomicInteger assertions=new AtomicInteger(), requests=new AtomicInteger();
    private final List<String> createdMemoryIds=new ArrayList<>();
    private String mode="all",stage="guard";
    @Override public void onCreate(Bundle args){super.onCreate(args);if(args!=null)mode=args.getString("context","all");start();}
    @Override public void onStart(){
        Bundle report=new Bundle();Object chat=null,credentials=null,library=null;SharedPreferences chats=null;
        String session=null,previousSelection="";SSLSocketFactory prior=HttpsURLConnection.getDefaultSSLSocketFactory();
        try{
            require(Arrays.asList("all","history","memory").contains(mode),"known context fixture mode");
            require(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk_gphone")||Build.MODEL.contains("Android SDK"),"isolated emulator required");
            Activity app=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();require(!(Boolean)field(app,"ready")&&((String)field(app,"server")).isEmpty(),"unconnected test app required");
            chat=field(app,"localAgentUi");final Object local=chat;credentials=field(chat,"credentials");
            require(method(credentials,"load").invoke(credentials)==null,"must not replace another configured model");
            Object memoryUi=field(chat,"memory");library=field(memoryUi,"memory");
            String fixtureModel = "context-fixture-" + java.util.UUID.randomUUID().toString().substring(0, 8);
            require(((List<?>)method(library,"list").invoke(library)).isEmpty(),"fixture starts with empty private memory library");
            chats=app.getSharedPreferences("local_agent_chats",0);previousSelection=chats.getString("selected","");
            SSLContext tls=tls();HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            try(ServerSocket server=tls.getServerSocketFactory().createServerSocket()){
                server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));server.setSoTimeout(400);
                Class<?> type=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                Constructor<?> ctor=type.getDeclaredConstructor(String.class,String.class,String.class);ctor.setAccessible(true);
                Object config=ctor.newInstance("https://127.0.0.1:"+server.getLocalPort(),fixtureModel,KEY);method(credentials,"save",type).invoke(credentials,config);
                ui(()->{method(local,"open").invoke(local);return null;});LocalAgentCalendarSmoke.chatOption(this, "新建");session=(String)field(chat,"sessionId");
                if(!"history".equals(mode))verifyMemory(app,chat,memoryUi,library,server,report);
                final boolean compact=!"memory".equals(mode);
                JSONArray original=compact?historyFixture():new JSONArray();JSONArray log=transcript(original);
                ui(()->{setField(local,"history",new JSONArray(original.toString()));setField(local,"transcript",new JSONArray(log.toString()));method(local,"save").invoke(local);method(local,"render").invoke(local);return null;});
                int originalChars=original.toString().length();
                if(compact)require(original.length()>160&&originalChars>125000,"synthetic long chat exceeds old message cutoff and compression threshold");
                quiet(server,"preparing history and selecting memory");
                stage=compact?"real_compacted_https_round_trip":"selected_memory_https_round_trip";
                AtomicReference<Throwable> error=new AtomicReference<>();server.setSoTimeout(20000);
                Thread responder=new Thread(()->{try{exchange(server,compact,original,0,report);exchange(server,compact,original,1,report);}catch(Throwable failure){error.set(failure);}},"local-context-https-fixture");
                responder.setDaemon(true);responder.start();
                setComposer(chat,QUESTION);clickDescription("发送给手机 Agent",false);
                responder.join(45000);if(error.get()!=null)throw new IllegalStateException("fixture HTTPS",error.get());require(!responder.isAlive(),"two real HTTPS rounds finish");
                long deadline=SystemClock.elapsedRealtime()+10000;while(ui(()->(Boolean)field(local,"running"))&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(60);
                require(!(Boolean)field(chat,"running"),"normal UI send completes");
                JSONArray completed=(JSONArray)field(chat,"history");
                require(completed.length()==original.length()+4,"local history retains every original message plus new user, call, result and final answer");
                for(int i=0;i<original.length();i++)require(original.getJSONObject(i).toString().equals(completed.getJSONObject(i).toString()),"original local history row preserved "+i);
                require(ANSWER.equals(completed.getJSONObject(completed.length()-1).optString("content")),"controlled final answer committed to original chat");
                JSONObject persisted=new JSONObject(chats.getString("chat:"+session,"{}"));JSONArray stored=persisted.getJSONArray("history");
                require(stored.toString().equals(completed.toString()),"full local history durably stored, not replaced by compressed request");
                JSONArray storedLog=persisted.getJSONArray("transcript");
                for(int i=0;i<log.length();i++)require(log.getJSONObject(i).toString().equals(storedLog.getJSONObject(i).toString()),"original visible transcript row preserved "+i);
                require(!stored.toString().contains("[较早上下文已压缩]"),"request-only compression marker absent from original local history");
                if(!"history".equals(mode))for(String body:BODIES)require(!persisted.toString().contains(body),"decrypted private memory absent from saved chat");
                require(awaitNode(ANSWER,false,false)!=null,"normal native conversation displays completed answer");
                stage="model_usage_after_two_https_responses";
                clickDescription("模型设置，",true);
                clickDescription("模型配置：",true);
                click("修改这项配置");
                click("模型用量");
                for(String range:new String[]{"今天","近 7 日","全部"}){
                    clickDescription("用量范围："+range,false);
                    awaitNode("OpenAI 兼容 · "+fixtureModel,false,false);
                    Object usageUi=field(chat,"usageUi");
                    String metrics=ui(()->{
                        Dialog usageDialog=(Dialog)field(field(usageUi,"sheet"),"dialog");
                        return modelMetrics(usageDialog.getWindow().getDecorView(),"OpenAI 兼容 · "+fixtureModel);
                    });
                    require(metrics.contains("请求 2 次") && metrics.contains("未返回 1"),"two HTTP responses and one missing usage through "+range);
                    require(metrics.contains("输入 137 token") && metrics.contains("输出 19 token") && metrics.contains("其中缓存读取 7 token"),"provider token counts displayed per model");
                }
                click("关闭");
                report.putBoolean("provider_reported_usage_verified",true);
                stage="ask_usage_without_model";
                method(credentials,"clear").invoke(credentials);
                require(method(credentials,"load").invoke(credentials)==null,"usage question can run with no model configured");
                setComposer(chat,"/用量 近7天");clickDescription("发送给手机 Agent",false);
                long finishBy=SystemClock.elapsedRealtime()+8000;
                while(ui(()->(Boolean)field(local,"running"))&&SystemClock.elapsedRealtime()<finishBy)SystemClock.sleep(60);
                JSONArray afterUsage=(JSONArray)field(chat,"history");
                JSONObject answer=afterUsage.getJSONObject(afterUsage.length()-1);
                String summary=answer.getString("content");
                require("assistant".equals(answer.getString("role")) && summary.contains("输入") && summary.contains("输出")
                        && summary.contains("用量"),"account-free local usage response appended to chat");
                report.putBoolean("offline_chat_usage_verified",true);
                server.setSoTimeout(400);quiet(server,"completed context test");
                report.putBoolean("local_history_preserved",true);report.putInt("local_history_messages",stored.length());report.putInt("original_history_chars",originalChars);
            }
            report.putBoolean("ok",true);
        }catch(Throwable failure){report.putBoolean("ok",false);report.putString("stage",stage);for(int i=0;failure!=null&&i<4;i++,failure=failure.getCause())report.putString("error_"+i,failure.getClass().getSimpleName()+": "+failure.getMessage());}
        finally{
            HttpsURLConnection.setDefaultSSLSocketFactory(prior);
            try{
                if(chat!=null){final Object local=chat;ui(()->{method(local,"close").invoke(local);return null;});if(session!=null){Object checkpoints=field(chat,"checkpoints");method(checkpoints,"discard",String.class).invoke(checkpoints,session);}}
                if(library!=null)for(String id:createdMemoryIds)method(library,"forget",String.class).invoke(library,id);
                if(credentials!=null){Object config=method(credentials,"load").invoke(credentials);if(config!=null&&KEY.equals(field(config,"apiKey")))method(credentials,"clear").invoke(credentials);}
                if(chats!=null&&session!=null){JSONArray old=new JSONArray(chats.getString("index","[]")),remaining=new JSONArray();for(int i=0;i<old.length();i++)if(!session.equals(old.optString(i)))remaining.put(old.optString(i));SharedPreferences.Editor edit=chats.edit().remove("chat:"+session).putString("index",remaining.toString());if(previousSelection.isEmpty())edit.remove("selected");else edit.putString("selected",previousSelection);require(edit.commit(),"remove only owned fixture chat");}
            }catch(Exception cleanup){report.putBoolean("ok",false);report.putString("cleanup",cleanup.getClass().getSimpleName()+": "+cleanup.getMessage());}
        }
        report.putString("context",mode);report.putInt("https_requests",requests.get());report.putInt("assertions",assertions.get());finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void verifyMemory(Activity app,Object chat,Object memoryUi,Object library,ServerSocket server,Bundle report)throws Exception{
        stage="native_memory_search_selection";LocalAgentCalendarSmoke.chatOption(this, "记忆与资料");click("管理记忆与资料");
        for(int i=0;i<TITLES.length;i++){
            click("添加记忆或资料");if(i==1)click("个人资料");final int index=i;
            ui(()->{Dialog editor=latest(memoryUi);editHint(editor,"标题").setText(TITLES[index]);editHint(editor,"只填写你愿意保存的内容").setText(BODIES[index]);editHint(editor,"检索标签（可选，空格或逗号分隔）").setText(TAGS[index]);return null;});
            click("保存到本机");awaitNode(i==1?"个人资料 · "+TITLES[i]:"记忆 · "+TITLES[i],true,true);
            for(Object entry:(List<?>)method(library,"list").invoke(library)){String id=(String)field(entry,"id");if(!createdMemoryIds.contains(id))createdMemoryIds.add(id);}
        }
        require(createdMemoryIds.size()==3,"three independently encrypted user-created memory records");
        require(((Set<?>)field(chat,"selectedMemory")).isEmpty(),"creating memory grants no automatic selection");
        click("返回选择");search("bodyneedle-mint");
        require(option(TITLES[0])!=null&&option(TITLES[1])==null&&option(TITLES[2])==null,"body search is local and case-insensitive");
        search("茶饮 bodyneedle-mint");require(option(TITLES[0])!=null&&option(TITLES[1])==null,"multi-word search matches title and body together");
        clickDescription("选用记忆："+TITLES[0],false);search("海港城");click("个人资料");
        require(option(TITLES[1])!=null&&option(TITLES[0])==null,"profile filter combines with body search");clickDescription("选用记忆："+TITLES[1],false);
        click("清空搜索");require(option(TITLES[1])!=null&&option(TITLES[0])==null,"clearing search preserves profile type filter");click("全部");click("只看已选");
        require(option(TITLES[0])!=null&&option(TITLES[1])!=null&&option(TITLES[2])==null,"selection persists across search and type changes");
        click("只看已选");require(option(TITLES[2])!=null,"unselected item returns when selected-only filter is off");click("用于当前对话");
        Set<?> selected=(Set<?>)field(chat,"selectedMemory");require(selected.size()==2,"only two explicitly chosen records attached to chat");Set<?> before=new HashSet<>(selected);
        LocalAgentCalendarSmoke.chatOption(this, "记忆与资料");search("qa_tag_hill");require(option(TITLES[2])!=null&&option(TITLES[0])==null,"local keyword tags searchable without matching body");clickDescription("选用记忆："+TITLES[2],false);click("取消");
        require(before.equals(field(chat,"selectedMemory")),"canceling changed search selection leaves chat selection unchanged");
        byte[] encrypted=Files.readAllBytes(new File(app.getFilesDir(),"local-agent-memory/memory.bin").toPath());String raw=new String(encrypted,StandardCharsets.UTF_8);
        for(String body:BODIES)require(!raw.contains(body),"searchable memory remains ciphertext on disk");for(String tag:TAGS)require(!raw.contains(tag),"search keyword tags remain ciphertext on disk");
        quiet(server,"local multi-record memory creation, search and explicit selection");report.putBoolean("memory_search_selection",true);
    }
    static JSONArray historyFixture()throws Exception{
        JSONArray rows=new JSONArray();
        for(int i=0;i<100;i++){
            rows.put(message("user","QA 旧问题 "+i+"：请记住这只是隔离验收，不要执行历史操作。"));
            if(i%10==5){String id="past_clock_"+i;rows.put(toolMessage(id));rows.put(new JSONObject().put("role","tool").put("tool_call_id",id).put("content","QA_OLD_TOOL_"+i+" "+repeat("result-",500)));}
            rows.put(message("assistant","QA_OLD_ANSWER_"+i+" "+(i%4==0?repeat("history-",625):"旧回复短文本，保留在完整本机会话中。")));
        }
        return rows;
    }
    private static JSONArray transcript(JSONArray history)throws Exception{JSONArray rows=new JSONArray();for(int i=0;i<history.length();i++){JSONObject item=history.getJSONObject(i);if(!"tool".equals(item.optString("role"))&&!item.has("tool_calls"))rows.put(new JSONObject().put("role",item.getString("role")).put("content",item.optString("content")).put("text",item.optString("content")));}return rows;}
    private void exchange(ServerSocket server,boolean compact,JSONArray original,int round,Bundle report)throws Exception{
        try(Socket socket=server.accept()){
            socket.setSoTimeout(15000);InputStream input=new BufferedInputStream(socket.getInputStream());require("POST /v1/chat/completions HTTP/1.1".equals(line(input)),"configured loopback completion route only");
            int size=-1;boolean auth=false;for(String header;!(header=line(input)).isEmpty();){String[] part=header.split(":",2);if("Content-Length".equalsIgnoreCase(part[0]))size=Integer.parseInt(part[1].trim());if("Authorization".equalsIgnoreCase(part[0]))auth=("Bearer "+KEY).equals(part[1].trim());}
            require(auth&&size>0&&size<1000000,"bounded request and synthetic credential only");byte[] data=new byte[size];new DataInputStream(input).readFully(data);JSONObject request=new JSONObject(new String(data,StandardCharsets.UTF_8));JSONArray messages=request.getJSONArray("messages");
            String wire=messages.toString();int newQuestions=0;Set<String> calls=new HashSet<>(),results=new HashSet<>();
            for(int i=0;i<messages.length();i++){
                JSONObject message=messages.getJSONObject(i);if("user".equals(message.optString("role"))&&QUESTION.equals(message.optString("content")))newQuestions++;
                JSONArray tools=message.optJSONArray("tool_calls");if(tools!=null)for(int j=0;j<tools.length();j++)require(calls.add(tools.getJSONObject(j).getString("id")),"unique tool call ID in compacted request");
                if("tool".equals(message.optString("role")))require(results.add(message.getString("tool_call_id")),"unique tool result ID in compacted request");
            }
            require(newQuestions==1,"new question preserved verbatim exactly once");require(calls.equals(results),"all historical and current tool calls have exactly matching result IDs");
            if(compact){
                require(wire.contains("[较早上下文已压缩]"),"real network request contains deterministic compression marker");require(wire.length()<original.toString().length()*0.80,"older context materially shrinks on actual wire");
                for(int i=5;i<100;i+=10)require(calls.contains("past_clock_"+i),"historical tool pair retained "+i);
                for(int i=0;i<original.length();i++){JSONObject old=original.getJSONObject(i);if(!"user".equals(old.optString("role")))continue;boolean found=false;for(int j=0;j<messages.length();j++){JSONObject actual=messages.getJSONObject(j);if("user".equals(actual.optString("role"))&&old.getString("content").equals(actual.optString("content"))){found=true;break;}}require(found,"original user question remains intact on wire "+i);}
                report.putInt("compressed_request_chars_"+round,wire.length());
            }
            if(!"history".equals(mode)){require(wire.contains(BODIES[0])&&wire.contains(BODIES[1])&&!wire.contains(BODIES[2]),"only explicitly selected private memory enters model request");for(String tag:TAGS)require(!wire.contains(tag),"local search tags not included in model context");}
            require(!request.toString().contains("_localQueueReceipt"),"private receipt marker never enters provider request");
            if(round==1){require(calls.contains("qa_live_clock"),"actual newly executed tool pair survives second compressed request");JSONObject result=null;for(int i=0;i<messages.length();i++){JSONObject item=messages.getJSONObject(i);if("qa_live_clock".equals(item.optString("tool_call_id")))result=item;}require(result!=null&&!result.optString("content").isEmpty(),"actual device clock produces result");long clock=java.time.ZonedDateTime.parse(result.getString("content")).toInstant().toEpochMilli();require(Math.abs(System.currentTimeMillis()-clock)<60000,"new clock result matches actual device time");report.putInt("new_device_reads",1);}
            requests.incrementAndGet();JSONObject reply=round==0?toolMessage("qa_live_clock"):message("assistant",ANSWER);
            JSONObject response=new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason",round==0?"tool_calls":"stop").put("message",reply)));
            if(round==0) response.put("usage",new JSONObject().put("prompt_tokens",137).put("completion_tokens",19).put("total_tokens",156)
                    .put("prompt_tokens_details",new JSONObject().put("cached_tokens",7)));
            byte[] body=response.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
        }
    }
    private static String modelMetrics(View root,String heading){
        if(!(root instanceof ViewGroup))return "";
        ViewGroup group=(ViewGroup)root;
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child instanceof android.widget.TextView && heading.contentEquals(((android.widget.TextView)child).getText())
                    && i+1<group.getChildCount() && group.getChildAt(i+1) instanceof android.widget.TextView)
                return ((android.widget.TextView)group.getChildAt(i+1)).getText().toString();
            String found=modelMetrics(child,heading);
            if(!found.isEmpty())return found;
        }
        return "";
    }
    private static JSONObject message(String role,String content)throws Exception{return new JSONObject().put("role",role).put("content",content);}
    private static JSONObject toolMessage(String id)throws Exception{return message("assistant","").put("tool_calls",new JSONArray().put(new JSONObject().put("id",id).put("type","function").put("function",new JSONObject().put("name","read_clock").put("arguments","{}"))));}
    private static String repeat(String text,int count){StringBuilder result=new StringBuilder();for(int i=0;i<count;i++)result.append(text);return result.toString();}
    private void search(String query)throws Exception{AccessibilityNodeInfo input=awaitNode("搜索标题、正文或标签",true,false);Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,query);require(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args),"enter native local search query");waitForIdleSync();SystemClock.sleep(150);}
    private AccessibilityNodeInfo option(String title){return find(getUiAutomation().getRootInActiveWindow(),"选用记忆："+title,true,false);}
    private static Dialog latest(Object ui)throws Exception{List<?> sheets=(List<?>)field(ui,"sheets");return(Dialog)field(sheets.get(sheets.size()-1),"dialog");}
    private static EditText editHint(Dialog dialog,String hint){EditText found=editHint(dialog.getWindow().getDecorView(),hint);if(found==null)throw new IllegalStateException("editor input missing: "+hint);return found;}
    private static EditText editHint(View view,String hint){if(view instanceof EditText&&hint.contentEquals(((EditText)view).getHint()))return(EditText)view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){EditText found=editHint(group.getChildAt(i),hint);if(found!=null)return found;}}return null;}
    private void setComposer(Object chat,String text)throws Exception{ui(()->{((EditText)field(chat,"input")).setText(text);return null;});}
    private SSLContext tls()throws Exception{
        KeyStore store=KeyStore.getInstance("PKCS12");char[] password="fixture-only".toCharArray();try(InputStream input=getContext().getAssets().open("loopback-test.p12")){store.load(input,password);}KeyManagerFactory keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());keys.init(store,password);X509Certificate fixture=(X509Certificate)store.getCertificate("fixture");
        X509TrustManager pinned=new X509TrustManager(){public void checkClientTrusted(X509Certificate[] chain,String auth)throws CertificateException{throw new CertificateException();}public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{if(chain.length!=1||!fixture.equals(chain[0]))throw new CertificateException();}public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[]{fixture};}};SSLContext tls=SSLContext.getInstance("TLS");tls.init(keys.getKeyManagers(),new TrustManager[]{pinned},null);return tls;
    }
    private static String line(InputStream input)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();for(;;){int c=input.read();if(c<0)throw new EOFException();if(c==10)break;if(c!=13)out.write(c);if(out.size()>8192)throw new IllegalStateException("oversized header");}return out.toString("US-ASCII");}
    private void quiet(ServerSocket server,String why)throws Exception{try(Socket unexpected=server.accept()){throw new IllegalStateException("unexpected network during "+why);}catch(SocketTimeoutException expected){require(true,"zero network during "+why);}}
    private void click(String label)throws Exception{clickNode(awaitNode(label,false,false),label);}
    private void clickDescription(String label,boolean prefix)throws Exception{clickNode(awaitNode(label,true,prefix),label);}
    private void clickNode(AccessibilityNodeInfo node,String label)throws Exception{while(node!=null&&!node.isClickable())node=node.getParent();if(node!=null)node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());require(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"native click "+label);waitForIdleSync();SystemClock.sleep(100);}
    private AccessibilityNodeInfo awaitNode(String label,boolean description,boolean prefix)throws Exception{long end=SystemClock.elapsedRealtime()+8000;do{AccessibilityNodeInfo found=find(getUiAutomation().getRootInActiveWindow(),label,description,prefix);if(found!=null)return found;SystemClock.sleep(70);}while(SystemClock.elapsedRealtime()<end);throw new IllegalStateException("UI control not found: "+label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label,boolean description,boolean prefix){if(root==null)return null;CharSequence value=description?root.getContentDescription():root.getText();if(value!=null&&(prefix?value.toString().startsWith(label):label.contentEquals(value)))return root;if(!description&&root.getContentDescription()!=null&&root.getContentDescription().toString().startsWith(label+"，"))return root;for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo found=find(root.getChild(i),label,description,prefix);if(found!=null)return found;}return null;}
    private <T>T ui(Callable<T> task)throws Exception{AtomicReference<T> result=new AtomicReference<>();AtomicReference<Exception> error=new AtomicReference<>();runOnMainSync(()->{try{result.set(task.call());}catch(Exception failure){error.set(failure);}});if(error.get()!=null)throw error.get();return result.get();}
    private static Object field(Object owner,String name)throws Exception{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}
    private static void setField(Object owner,String name,Object value)throws Exception{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);field.set(owner,value);}
    private static Method method(Object owner,String name,Class<?>...args)throws Exception{Method method=owner.getClass().getDeclaredMethod(name,args);method.setAccessible(true);return method;}
    private void require(boolean condition,String why){assertions.incrementAndGet();if(!condition)throw new IllegalStateException(why);}
}
