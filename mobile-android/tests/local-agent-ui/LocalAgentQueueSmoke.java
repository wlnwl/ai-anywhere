package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

/** Queue UI + pinned loopback HTTPS only; modes all, seed, verify (force-stop between the latter two). */
public final class LocalAgentQueueSmoke extends Instrumentation {
    private static final String KEY="isolated-queue-fixture-only", PREFS="local_agent_queue_qa";
    private static final String A="QA 队列甲，请只回复甲", B="QA 队列乙，请只回复乙", C="QA 队列丙，请只回复丙", REMOVE="QA 此项应在执行前移除";
    private static final String DRAFT="保留当前聊天中未加入队列的新草稿", DURING="队列执行期间保留这份新草稿";
    private final AtomicInteger assertions=new AtomicInteger(), requests=new AtomicInteger();
    private String mode="all",stage="emulator_guard";
    private CountDownLatch responseGate;
    @Override public void onCreate(Bundle args){super.onCreate(args);if(args!=null)mode=args.getString("queue","all");start();}
    @Override public void onStart(){
        Bundle report=new Bundle();Activity activity=null;Object local=null,credentials=null,queue=null;
        String session=null,originalSelection="";boolean keepSeed=false;
        SharedPreferences fixture=null,chats=null;
        ServerSocket prebound=null;
        SSLSocketFactory previous=HttpsURLConnection.getDefaultSSLSocketFactory();
        try{
            require(Arrays.asList("all","seed","verify").contains(mode),"known fixture mode");
            require(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk_gphone")||Build.MODEL.contains("Android SDK"),"isolated emulator required");
            SSLContext tls=tls();HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            if("verify".equals(mode)){
                int savedPort=getTargetContext().getSharedPreferences(PREFS,0).getInt("port",0);
                require(savedPort>0&&savedPort<65536,"seeded loopback port required");
                // Listen before MainActivity is created so even an erroneous startup request is observable.
                prebound=tls.getServerSocketFactory().createServerSocket();prebound.setReuseAddress(true);
                prebound.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),savedPort));
            }
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            waitForIdleSync();final Activity app=activity;
            require(!(Boolean)field(app,"ready")&&((String)field(app,"server")).isEmpty(),"unconnected test app required");
            local=field(app,"localAgentUi");final Object chat=local;credentials=field(chat,"credentials");
            fixture=app.getSharedPreferences(PREFS,0);chats=app.getSharedPreferences("local_agent_chats",0);
            Object config=method(credentials,"load").invoke(credentials);
            if("verify".equals(mode))require(config!=null&&KEY.equals(field(config,"apiKey"))&&!fixture.getString("session","").isEmpty(),"verify requires only our seeded fixture");
            else require(config==null&&!fixture.contains("session"),"must not replace another configured model or unfinished fixture");
            int port=config==null?0:new URI((String)field(config,"endpoint")).getPort();
            try(ServerSocket server=prebound==null?tls.getServerSocketFactory().createServerSocket():prebound){
                if(!server.isBound()){server.setReuseAddress(true);server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),port));}server.setSoTimeout(350);
                if(config==null){
                    Class<?> type=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                    Constructor<?> ctor=type.getDeclaredConstructor(String.class,String.class,String.class);ctor.setAccessible(true);
                    config=ctor.newInstance("https://127.0.0.1:"+server.getLocalPort(),"queue-fixture",KEY);
                    method(credentials,"save",type).invoke(credentials,config);
                }
                Class<?> queueType=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentQueue");
                Constructor<?> ctor=queueType.getDeclaredConstructor(Context.class);ctor.setAccessible(true);queue=ctor.newInstance(app);final Object store=queue;
                if("verify".equals(mode)){
                    session=fixture.getString("session","");originalSelection=fixture.getString("previous","");
                    ui(()->{method(chat,"open").invoke(chat);return null;});
                    require(session.equals(field(chat,"sessionId")),"same original chat restored after process restart");
                    stage="restart_preserves_pending_without_auto_start";
                    require(DRAFT.equals(draft(chat)),"independent composer draft persisted through force-stop");
                    assertQueue(store,session,A,B);assertPending(store,session);
                    quiet(server,"process restart and chat reopen");openQueue();assertQueue(store,session,A,B);
                    click("关闭");openQueue();quiet(server,"opening and reopening restored queue");
                }else{
                    originalSelection=chats.getString("selected","");
                    ui(()->{method(chat,"open").invoke(chat);return null;});
                    String previousSession=(String)field(chat,"sessionId");chooseChatAction("新建");session=(String)field(chat,"sessionId");
                    require(!previousSession.equals(session),"fixture has its own native new chat");
                    setDraft(chat,DRAFT);openQueue();
                    stage="native_enqueue_reorder_remove";
                    add(A,chat);add(B,chat);
                    if("all".equals(mode)){
                        add(REMOVE,chat);add(C,chat);assertQueue(store,session,A,B,REMOVE,C);
                        select(3,REMOVE);click("移除消息");waitQueue(store,session,A,B,C);
                        select(3,C);click("上移");waitQueue(store,session,A,C,B);
                        select(2,C);click("下移");waitQueue(store,session,A,B,C);
                        select(3,C);click("上移");waitQueue(store,session,A,C,B);
                    }else assertQueue(store,session,A,B);
                    require(DRAFT.equals(draft(chat)),"queue management does not overwrite independent composer draft");
                    quiet(server,"adding, moving and removing queued text");
                }
                final String owner=session;
                byte[] encrypted=Files.readAllBytes(new File(app.getNoBackupFilesDir(),"local-agent-queue/"+owner+".bin").toPath());
                String raw=new String(encrypted,StandardCharsets.UTF_8);
                require(encrypted.length>30&&!raw.contains(A)&&!raw.contains(B)&&!raw.contains(KEY),"actual Android Keystore queue file contains neither clear text nor credential");
                if("seed".equals(mode)){
                    assertPending(store,owner);click("关闭");
                    require(fixture.edit().putString("session",owner).putString("previous",originalSelection).putInt("port",server.getLocalPort()).commit(),"fixture restart identity durably recorded");
                    ui(()->{method(chat,"close").invoke(chat);return null;});
                    quiet(server,"closing seed chat");keepSeed=true;
                    report.putInt("pending",2);report.putString("next","force-stop this isolated target, then run -e queue verify");
                }else{
                    stage="explicit_start_serial_https_and_draft_preservation";
                    String[] expected="all".equals(mode)?new String[]{A,C,B}:new String[]{A,B};
                    CountDownLatch firstReceived=new CountDownLatch(1),releaseFirst=new CountDownLatch(1);
                    responseGate=releaseFirst;
                    AtomicReference<Throwable> serverFailure=new AtomicReference<>();server.setSoTimeout(18000);
                    Thread responder=new Thread(()->{
                        try{for(int i=0;i<expected.length;i++)exchange(server,expected,i,firstReceived,releaseFirst);}
                        catch(Throwable failure){serverFailure.set(failure);firstReceived.countDown();}
                    },"local-queue-https-fixture");responder.setDaemon(true);responder.start();
                    click("开始顺序执行");
                    require(firstReceived.await(18,TimeUnit.SECONDS),"first request starts only after explicit queue command");
                    if(serverFailure.get()!=null)throw new IllegalStateException("fixture server",serverFailure.get());
                    server.setSoTimeout(400);quiet(server,"first queued request still awaiting its response");server.setSoTimeout(18000);
                    closeQueueIfShowing();
                    setDraft(chat,DURING);
                    require(owner.equals(field(chat,"sessionId"))&&DURING.equals(draft(chat)),"new independent draft editable while first queued request waits");
                    releaseFirst.countDown();responder.join(55000);
                    if(serverFailure.get()!=null)throw new IllegalStateException("fixture server",serverFailure.get());
                    require(!responder.isAlive(),"all expected serial HTTPS replies completed");
                    long deadline=SystemClock.elapsedRealtime()+15000;
                    while(SystemClock.elapsedRealtime()<deadline){
                        if(!(Boolean)field(chat,"running")&&items(store,owner).isEmpty())break;
                        SystemClock.sleep(70);
                    }
                    require(!(Boolean)field(chat,"running")&&items(store,owner).isEmpty(),"all queued items committed and removed before queue stops");
                    require(DURING.equals(draft(chat))&&owner.equals(field(chat,"sessionId")),"serial processing preserves latest independent draft and original chat");
                    JSONArray transcript=(JSONArray)field(chat,"transcript");List<String> actual=new ArrayList<>();
                    for(int i=0;i<transcript.length();i++){
                        JSONObject row=transcript.getJSONObject(i);
                        if("assistant".equals(row.optString("role"))&&row.optString("text").startsWith("QA 顺序回执："))actual.add(row.optString("text").substring("QA 顺序回执：".length()));
                    }
                    require(actual.equals(Arrays.asList(expected)),"actual UI answers are ordered exactly like queue, once each");
                    require(!transcript.toString().contains(REMOVE),"removed item never submitted or displayed as executed");
                    server.setSoTimeout(500);quiet(server,"queue drained");
                    openQueue();require(items(store,owner).isEmpty(),"completed queue remains empty on manager reopen");quiet(server,"completed manager reopen");
                    report.putInt("completed",expected.length);report.putBoolean("draft_preserved",true);report.putBoolean("ordered_serial_requests",true);
                    if("all".equals(mode)){
                        stage="native_chat_delete_clears_pending_queue";
                        add(A,chat);add(B,chat);waitQueue(store,owner,A,B);assertPending(store,owner);click("关闭");
                        Object pending=centerEntry(chat,owner);
                        require(pending!=null&&((Integer)field(pending,"pendingCount"))==2,"task center includes both pending messages before chat deletion");
                        String title=((JSONObject)field(chat,"session")).getString("title");
                        chooseChatAction("打开手机任务中心");awaitNode("任务："+title+"，",true,true);click("关闭");
                        chooseChatAction("对话");click("删除当前对话");awaitNode("删除当前对话？",false,false);
                        require(chats.contains("chat:"+owner)&&items(store,owner).size()==2,"native delete confirmation preserves chat and pending messages before acceptance");
                        click("删除");
                        long removedDeadline=SystemClock.elapsedRealtime()+10000;
                        while(SystemClock.elapsedRealtime()<removedDeadline&&(chats.contains("chat:"+owner)||owner.equals(field(chat,"sessionId"))))SystemClock.sleep(70);
                        require(!chats.contains("chat:"+owner)&&!owner.equals(field(chat,"sessionId")),"confirmed native deletion removes original chat and selects a fresh chat");
                        session=(String)field(chat,"sessionId"); // Clean up only the replacement created by this fixture's native delete flow.
                        require(!chats.getString("index","[]").contains(owner)&&!owner.equals(chats.getString("selected","")),"deleted chat is absent from the chat index and selected identity");
                        require(items(store,owner).isEmpty()&&centerEntry(chat,owner)==null,"deleted chat has no pending queue or orphan task-center entry");
                        chooseChatAction("打开手机任务中心");awaitNode("当前对话队列",true,true);
                        require(find(getUiAutomation().getRootInActiveWindow(),"任务："+title+"，",true,true)==null,"native task center no longer displays deleted chat's queue");
                        quiet(server,"deleting pending chat and opening task center");click("关闭");
                        report.putBoolean("native_delete_clears_pending_queue",true);
                    }
                }
                report.putInt("https_requests",requests.get());report.putString("queue",mode);report.putBoolean("ok",true);
            }
        }catch(Throwable failure){
            report.putBoolean("ok",false);report.putString("stage",stage);
            for(int i=0;failure!=null&&i<4;i++,failure=failure.getCause())report.putString("error_"+i,failure.getClass().getSimpleName()+": "+failure.getMessage());
        }finally{
            if(responseGate!=null)responseGate.countDown();
            if(prebound!=null)try{prebound.close();}catch(Exception ignored){}
            HttpsURLConnection.setDefaultSSLSocketFactory(previous);
            if(!keepSeed){
                if(local!=null)try{final Object chat=local;ui(()->{method(chat,"close").invoke(chat);return null;});}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","chat close failed");}
                if(queue!=null&&session!=null)try{cleanupQueue(queue,session);}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","queue fixture removal failed");}
                if(local!=null&&session!=null)try{Object checkpoints=field(local,"checkpoints");method(checkpoints,"discard",String.class).invoke(checkpoints,session);}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","checkpoint fixture removal failed");}
                if(credentials!=null)try{Object config=method(credentials,"load").invoke(credentials);if(config!=null&&KEY.equals(field(config,"apiKey")))method(credentials,"clear").invoke(credentials);}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","fixture credential removal failed");}
                if(chats!=null&&session!=null)try{
                    JSONArray old=new JSONArray(chats.getString("index","[]")),next=new JSONArray();for(int i=0;i<old.length();i++)if(!session.equals(old.optString(i)))next.put(old.optString(i));
                    SharedPreferences.Editor edit=chats.edit().remove("chat:"+session).putString("index",next.toString());if(originalSelection.isEmpty())edit.remove("selected");else edit.putString("selected",originalSelection);
                    require(edit.commit(),"only own fixture chat removed");
                }catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","fixture chat removal failed");}
                if(fixture!=null)fixture.edit().clear().commit();
            }
        }
        report.putInt("assertions",assertions.get());finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void exchange(ServerSocket server,String[] expected,int index,CountDownLatch received,CountDownLatch release)throws Exception{
        try(Socket socket=server.accept()){
            socket.setSoTimeout(15000);InputStream input=new BufferedInputStream(socket.getInputStream());
            require(line(input).equals("POST /v1/chat/completions HTTP/1.1"),"only configured local completion endpoint used");
            int size=-1;boolean auth=false;
            for(String header;!(header=line(input)).isEmpty();){String[] parts=header.split(":",2);if("Content-Length".equalsIgnoreCase(parts[0]))size=Integer.parseInt(parts[1].trim());if("Authorization".equalsIgnoreCase(parts[0]))auth=("Bearer "+KEY).equals(parts[1].trim());}
            require(auth&&size>0&&size<800000,"bounded request with only fixture credential");
            byte[] bytes=new byte[size];new DataInputStream(input).readFully(bytes);JSONObject request=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            JSONArray messages=request.getJSONArray("messages");String last="";int occurrences=0;
            for(int i=0;i<messages.length();i++){JSONObject message=messages.getJSONObject(i);if("user".equals(message.optString("role"))){last=message.optString("content");if(expected[index].equals(last))occurrences++;}}
            require(expected[index].equals(last)&&occurrences==1,"exact next queued message sent once in requested order");
            require(!request.toString().contains(DRAFT)&&!request.toString().contains(DURING)&&!request.toString().contains(REMOVE),"unsent composer text and removed queue entry never enter payload");
            require(!request.toString().contains("_localQueueReceipt") && !request.toString().contains("\"queueReceipt"),"private queue acknowledgement fields never enter model protocol payload");
            requests.incrementAndGet();
            if(index==0){received.countDown();require(release.await(20,TimeUnit.SECONDS),"UI released first fixture response");}
            byte[] body=new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason","stop")
                    .put("message",new JSONObject().put("role","assistant").put("content","QA 顺序回执："+expected[index])))).toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
        }
    }
    private SSLContext tls()throws Exception{
        KeyStore store=KeyStore.getInstance("PKCS12");char[] password="fixture-only".toCharArray();
        try(InputStream input=getContext().getAssets().open("loopback-test.p12")){store.load(input,password);}
        KeyManagerFactory keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());keys.init(store,password);
        X509Certificate fixture=(X509Certificate)store.getCertificate("fixture");
        X509TrustManager pinned=new X509TrustManager(){
            public void checkClientTrusted(X509Certificate[] chain,String auth)throws CertificateException{throw new CertificateException();}
            public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{if(chain.length!=1||!fixture.equals(chain[0]))throw new CertificateException();}
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[]{fixture};}
        };
        SSLContext context=SSLContext.getInstance("TLS");context.init(keys.getKeyManagers(),new TrustManager[]{pinned},null);return context;
    }
    private static String line(InputStream input)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();for(;;){int value=input.read();if(value<0)throw new EOFException();if(value==10)break;if(value!=13)out.write(value);if(out.size()>8192)throw new IllegalStateException("oversized fixture header");}return out.toString("US-ASCII");}
    private List<?> items(Object queue,String session)throws Exception{return(List<?>)method(queue,"list",String.class).invoke(queue,session);}
    private Object centerEntry(Object chat,String session)throws Exception{Object center=field(chat,"center"),titles=method(chat,"chatTitles").invoke(chat);for(Object entry:(List<?>)method(center,"list",java.util.Map.class).invoke(center,titles))if(session.equals(field(entry,"sessionId")))return entry;return null;}
    private void assertQueue(Object queue,String session,String...expected)throws Exception{List<String> actual=new ArrayList<>();for(Object item:items(queue,session))actual.add((String)field(item,"text"));require(actual.equals(Arrays.asList(expected)),"persisted queue has expected exact order");}
    private void waitQueue(Object queue,String session,String...expected)throws Exception{long end=SystemClock.elapsedRealtime()+5000;do{List<String> actual=new ArrayList<>();for(Object item:items(queue,session))actual.add((String)field(item,"text"));if(actual.equals(Arrays.asList(expected))){require(true,"native queue change persisted");return;}SystemClock.sleep(60);}while(SystemClock.elapsedRealtime()<end);assertQueue(queue,session,expected);}
    private void assertPending(Object queue,String session)throws Exception{for(Object item:items(queue,session))require("PENDING".equals(String.valueOf(field(item,"state"))),"all restored items still pending, never claimed automatically");}
    private void cleanupQueue(Object queue,String session)throws Exception{int remaining=items(queue,session).size();for(int i=0;i<remaining;i++){List<?> current=items(queue,session);if(current.isEmpty())break;Object item=current.get(0);method(queue,"remove",item.getClass()).invoke(queue,item);}require(items(queue,session).isEmpty(),"owned queue fixture removed");}
    private void chooseChatAction(String action) throws Exception {
        clickDescription("更多操作", false);
        clickDescription(action, false);
    }
    private void openQueue()throws Exception{chooseChatAction("打开本机消息队列");awaitNode("本机消息队列",false,false);awaitNode("添加待办消息",true,true);}
    private void closeQueueIfShowing()throws Exception{if(find(getUiAutomation().getRootInActiveWindow(),"本机消息队列",false,false)!=null)click("关闭");}
    private void add(String text,Object chat)throws Exception{click("添加待办消息");awaitNode("加入队列",false,false);List<AccessibilityNodeInfo> inputs=new ArrayList<>();inputNodes(getUiAutomation().getRootInActiveWindow(),inputs);require(inputs.size()==1,"single queue text input");Bundle value=new Bundle();value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);require(inputs.get(0).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,value),"queue text entered through native input");click("加入队列");awaitNode("本机消息队列",false,false);}
    private void select(int index,String text)throws Exception{clickDescription("队列第"+index+"项："+text,true);awaitNode("队列消息",false,false);}
    private void setDraft(Object chat,String text)throws Exception{ui(()->{((EditText)field(chat,"input")).setText(text);return null;});}
    private static String draft(Object chat)throws Exception{return((EditText)field(chat,"input")).getText().toString();}
    private static void inputNodes(AccessibilityNodeInfo node,List<AccessibilityNodeInfo> result){if(node==null)return;if("android.widget.EditText".contentEquals(node.getClassName()))result.add(node);for(int i=0;i<node.getChildCount();i++)inputNodes(node.getChild(i),result);}
    private void quiet(ServerSocket server,String why)throws Exception{try(Socket unexpected=server.accept()){throw new IllegalStateException("unexpected automatic request during "+why);}catch(SocketTimeoutException expected){require(true,"zero network during "+why);}}
    private void click(String label)throws Exception{AccessibilityNodeInfo node=awaitNode(label,false,false);clickNode(node,label);}
    private void clickDescription(String label,boolean prefix)throws Exception{clickNode(awaitNode(label,true,prefix),label);}
    private void clickNode(AccessibilityNodeInfo node,String label)throws Exception{while(node!=null&&!node.isClickable())node=node.getParent();if(node!=null)node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());require(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"click "+label);waitForIdleSync();SystemClock.sleep(120);}
    private AccessibilityNodeInfo awaitNode(String label,boolean description,boolean prefix)throws Exception{long end=SystemClock.elapsedRealtime()+7000;do{AccessibilityNodeInfo found=find(getUiAutomation().getRootInActiveWindow(),label,description,prefix);if(found!=null)return found;SystemClock.sleep(70);}while(SystemClock.elapsedRealtime()<end);throw new IllegalStateException("UI label not found: "+label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label,boolean description,boolean prefix){if(root==null)return null;CharSequence text=description?root.getContentDescription():root.getText();if(text!=null&&(prefix?text.toString().startsWith(label):label.contentEquals(text)))return root;
        if(!description&&root.getContentDescription()!=null&&root.getContentDescription().toString().startsWith(label+"，"))return root;
        for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo child=find(root.getChild(i),label,description,prefix);if(child!=null)return child;}return null;}
    private <T>T ui(Callable<T> action)throws Exception{AtomicReference<T> result=new AtomicReference<>();AtomicReference<Exception> failure=new AtomicReference<>();runOnMainSync(()->{try{result.set(action.call());}catch(Exception error){failure.set(error);}});if(failure.get()!=null)throw failure.get();return result.get();}
    private static Object field(Object owner,String name)throws Exception{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}
    private static Method method(Object owner,String name,Class<?>...args)throws Exception{Method method=owner.getClass().getDeclaredMethod(name,args);method.setAccessible(true);return method;}
    private void require(boolean value,String why){assertions.incrementAndGet();if(!value)throw new IllegalStateException(why);}
}
