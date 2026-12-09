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
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Two real local chats and Keystore checkpoints; every model connection is unexpected. */
public final class LocalAgentTaskCenterSmoke extends Instrumentation {
    private static final String KEY="isolated-task-center-fixture-only";
    private static final String QA="QA 任务 A：取回已完成的时钟结果";
    private static final String QB="QA 任务 B：保留已完成的时钟回执";
    private static final String ANSWER="QA 任务 A 已完成，以下为保存的真实时钟回执：";
    private final List<String> ownedChats=new ArrayList<>();
    private int assertions;
    private String stage="emulator_guard";
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle report=new Bundle();Activity activity=null;Object local=null,credentials=null,checkpoints=null;
        SharedPreferences chats=null;String originalSelection="";
        try{
            require(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk_gphone")||Build.MODEL.contains("Android SDK"),"isolated emulator required");
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();final Activity app=activity;
            require(!(Boolean)field(app,"ready")&&((String)field(app,"server")).isEmpty(),"unconnected fixture app required");
            local=field(app,"localAgentUi");final Object chat=local;
            credentials=field(chat,"credentials");checkpoints=field(chat,"checkpoints");
            require(method(credentials,"load").invoke(credentials)==null,"must not replace a real configured model");
            chats=app.getSharedPreferences("local_agent_chats",0);originalSelection=chats.getString("selected","");
            try(ServerSocket watcher=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))){
                watcher.setSoTimeout(300);
                Class<?> configType=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                Constructor<?> configCtor=configType.getDeclaredConstructor(String.class,String.class,String.class);configCtor.setAccessible(true);
                Object config=configCtor.newInstance("https://127.0.0.1:"+watcher.getLocalPort(),"task-center-fixture",KEY);
                method(credentials,"save",configType).invoke(credentials,config);
                ui(()->{method(chat,"open").invoke(chat);return null;});
                stage="two_native_chats_real_clock_checkpoints";
                String a=createChat(chat,"/手机 内存");
                String clockA=seed(app,chat,config,QA,true);
                setDraft(chat,"保留 A 的新草稿");
                String b=createChat(chat,"/手机 存储");
                String clockB=seed(app,chat,config,QB,false);
                setDraft(chat,"保留 B 的新草稿");
                require(!a.equals(b),"separate actual local chat IDs");
                require(!clockA.isEmpty()&&!clockB.isEmpty(),"actual production read_clock receipts used");
                File fileA=new File(app.getNoBackupFilesDir(),"local-agent-tasks/"+a+".bin");
                File fileB=new File(app.getNoBackupFilesDir(),"local-agent-tasks/"+b+".bin");
                byte[] encryptedA=Files.readAllBytes(fileA.toPath()),encryptedB=Files.readAllBytes(fileB.toPath());
                require(!new String(encryptedA,StandardCharsets.UTF_8).contains(QA)&&!new String(encryptedB,StandardCharsets.UTF_8).contains(QB),"real Android checkpoint files do not store question plaintext");
                quiet(watcher,"fixture creation");

                stage="cross_chat_list_refresh_is_read_only";
                openCenter();
                require(awaitNode("任务：/手机 内存，",true,true)!=null&&awaitNode("任务：/手机 存储，",true,true)!=null,"task list contains both original chats");
                for(int i=0;i<5;i++)click("刷新");
                require(b.equals(field(chat,"sessionId"))&&!(Boolean)field(chat,"running"),"list refresh keeps original selection and does not run");
                require(Arrays.equals(encryptedA,Files.readAllBytes(fileA.toPath()))&&Arrays.equals(encryptedB,Files.readAllBytes(fileB.toPath())),"refresh leaves both encrypted checkpoints byte-for-byte unchanged");
                quiet(watcher,"task list and five refreshes");
                clickDescription("任务：/手机 内存，",true);clickDescription("打开原对话，",true);
                awaitState(()->a.equals(field(chat,"sessionId")),"original A opens");
                require(a.equals(field(chat,"sessionId")),"opening A from B task list returns to exact original A");
                require(QA.equals(field(field(chat,"recovery"),"userText")),"A shows its own recovery question");
                require("保留 A 的新草稿".equals(draft(chat))&&!(Boolean)field(chat,"running"),"navigation preserves A draft without continuing");
                quiet(watcher,"open original A");

                stage="reuse_B_into_new_draft_keeps_original_tasks";
                Set<String> beforeReuse=chatIds(chats);
                openCenter();clickDescription("任务：/手机 存储，",true);clickDescription("复用为新草稿，",true);
                awaitState(()->!beforeReuse.contains((String)field(chat,"sessionId")),"reuse creates new chat");
                String c=(String)field(chat,"sessionId");
                require(!beforeReuse.contains(c),"reuse creates a distinct new chat C");ownedChats.add(c);
                require(QB.equals(draft(chat))&&field(chat,"recovery")==null&&!(Boolean)field(chat,"running"),"B question becomes unsent C draft only");
                require("保留 A 的新草稿".equals(savedDraft(chats,a))&&"保留 B 的新草稿".equals(savedDraft(chats,b)),"reuse preserves both original drafts");
                require(Arrays.equals(encryptedA,Files.readAllBytes(fileA.toPath()))&&Arrays.equals(encryptedB,Files.readAllBytes(fileB.toPath())),"reuse does not claim/delete/change original checkpoints");
                quiet(watcher,"reuse into draft");

                stage="discard_B_from_C_only_affects_B";
                openCenter();clickDescription("任务：/手机 存储，",true);clickDescription("放弃任务，",true);
                awaitNode("放弃这项任务？",false,false);
                require(fileB.exists(),"opening discard confirmation does not delete recovery");
                click("放弃任务");
                awaitState(()->!fileB.exists(),"confirmed background discard finishes");
                awaitNode("刷新",false,false);
                require(!fileB.exists()&&fileA.isFile(),"confirmed discard removes B checkpoint only");
                require(c.equals(field(chat,"sessionId"))&&QB.equals(draft(chat)),"discard B keeps C selected and its unsent draft");
                require(chats.contains("chat:"+b)&&"保留 B 的新草稿".equals(savedDraft(chats,b)),"discard retains B conversation and draft");
                quiet(watcher,"discard B");

                stage="completed_A_result_reused_only_in_original_chat";
                closeCenterIfShowing();openCenter();
                require(find(getUiAutomation().getRootInActiveWindow(),"任务：/手机 存储，",true,true)==null,"discarded B no longer listed as a task");
                clickDescription("任务：/手机 内存，",true);clickDescription("打开原对话，",true);
                awaitState(()->a.equals(field(chat,"sessionId")),"original A opens after discard");
                require(a.equals(field(chat,"sessionId")),"completed A is opened in correct original chat");
                ui(()->{View resume=(View)field(chat,"continueTask");require(resume.isShown()&&resume.performClick(),"explicit completed-result restore clicked");return null;});
                waitForIdleSync();require(!fileA.exists(),"chat result saved before completed checkpoint removed");
                JSONArray transcript=(JSONArray)field(chat,"transcript");int answers=0;
                for(int i=0;i<transcript.length();i++)if(transcript.getJSONObject(i).optString("text").equals(ANSWER+clockA))answers++;
                require(answers==1,"exact saved A answer appears once in A");
                require(!transcript.toString().contains(QB),"B task question/result never routed into A transcript");
                require("保留 A 的新草稿".equals(draft(chat))&&!(Boolean)field(chat,"running"),"restoring completed A retains its newer draft and performs no tool");
                require(!chats.getString("chat:"+b,"").contains(ANSWER)&&!chats.getString("chat:"+c,"").contains(ANSWER),"A answer is not persisted to B or reused draft C");
                quiet(watcher,"completed result restore");
                openCenter();
                require(find(getUiAutomation().getRootInActiveWindow(),"任务：/手机 内存，",true,true)==null
                        &&find(getUiAutomation().getRootInActiveWindow(),"任务：/手机 存储，",true,true)==null,"settled task list contains neither fixture task");
                click("刷新");quiet(watcher,"settled list refresh");
                report.putInt("source_chats",2);report.putInt("model_connections",0);report.putInt("real_clock_receipts",2);
                report.putBoolean("actual_keystore_checkpoints",true);report.putBoolean("reuse_creates_unsent_chat",true);
                report.putBoolean("completed_restore_without_replay",true);report.putBoolean("ok",true);
            }
        }catch(Throwable error){
            report.putBoolean("ok",false);report.putString("stage",stage);
            for(int i=0;error!=null&&i<4;i++,error=error.getCause())report.putString("error_"+i,error.getClass().getSimpleName()+": "+error.getMessage());
        }finally{
            final Object chat=local;
            if(chat!=null)try{ui(()->{method(chat,"close").invoke(chat);return null;});}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","close failed");}
            if(checkpoints!=null)for(String id:ownedChats)try{method(checkpoints,"discard",String.class).invoke(checkpoints,id);}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","checkpoint failed");}
            if(credentials!=null)try{Object value=method(credentials,"load").invoke(credentials);if(value!=null&&KEY.equals(field(value,"apiKey")))method(credentials,"clear").invoke(credentials);}catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","fixture credentials failed");}
            if(chats!=null)try{
                JSONArray before=new JSONArray(chats.getString("index","[]")),after=new JSONArray();
                for(int i=0;i<before.length();i++)if(!ownedChats.contains(before.optString(i)))after.put(before.optString(i));
                SharedPreferences.Editor edit=chats.edit().putString("index",after.toString());for(String id:ownedChats)edit.remove("chat:"+id);
                if(originalSelection.isEmpty())edit.remove("selected");else edit.putString("selected",originalSelection);
                require(edit.commit(),"only owned fixture chats cleaned");
            }catch(Exception error){report.putBoolean("ok",false);report.putString("cleanup","fixture chats failed");}
        }
        report.putInt("assertions",assertions);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private String createChat(Object chat,String question)throws Exception{
        Set<String> previous=chatIds((SharedPreferences)field(chat,"store"));
        clickDescription("更多操作",false);clickDescription("新建",false);String id=(String)field(chat,"sessionId");
        require(!previous.contains(id),"new chat ID did not replace an existing local conversation");ownedChats.add(id);
        ui(()->{((EditText)field(chat,"input")).setText(question);((View)field(chat,"send")).performClick();return null;});
        long end=SystemClock.elapsedRealtime()+10000;
        while(ui(()->(Boolean)field(chat,"running"))&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(40);
        require(!(Boolean)field(chat,"running"),"instant sample finishes without model");
        require(question.equals(((JSONObject)field(chat,"session")).getString("title")),"chat title created through actual send path");return id;
    }
    private String seed(Activity activity,Object chat,Object config,String question,boolean complete)throws Exception{
        Object store=field(chat,"checkpoints");String id=(String)field(chat,"sessionId");
        Class<?> snapshot=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentCheckpoint$Snapshot");
        Method save=method(store,"save",snapshot,JSONArray.class,String.class,String.class,String.class,int.class,int.class,int.class,String.class);
        Object checkpoint=method(store,"begin",String.class,String.class,config.getClass()).invoke(store,id,question,config);
        JSONArray history=new JSONArray(((JSONArray)field(chat,"history")).toString());
        history.put(new JSONObject().put("role","user").put("content",question));
        checkpoint=save.invoke(store,checkpoint,history,"READY","","",1,0,0,"");
        String callId=complete?"qa_clock_a":"qa_clock_b";
        JSONObject call=new JSONObject().put("id",callId).put("type","function").put("function",new JSONObject().put("name","read_clock").put("arguments","{}"));
        history.put(new JSONObject().put("role","assistant").put("content","").put("tool_calls",new JSONArray().put(call)));
        checkpoint=save.invoke(store,checkpoint,history,"TOOL_RUNNING","read_clock",callId,1,1,0,"");
        Object tools=field(chat,"tools");Class<?> cancellation=activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
        Object token=Proxy.newProxyInstance(cancellation.getClassLoader(),new Class<?>[]{cancellation},(proxy,method,args)->"isCancelled".equals(method.getName())?false:null);
        String result=(String)method(tools,"execute",String.class,JSONObject.class,cancellation).invoke(tools,"read_clock",new JSONObject(),token);
        history.put(new JSONObject().put("role","tool").put("tool_call_id",callId).put("content",result));
        checkpoint=save.invoke(store,checkpoint,history,"TOOL_DONE","","",1,1,1,"");
        if(complete){history.put(new JSONObject().put("role","assistant").put("content",ANSWER+result));save.invoke(store,checkpoint,history,"COMPLETE","","",2,1,1,ANSWER+result);}
        ui(()->{method(chat,"addRow",String.class,String.class).invoke(chat,"user",question);((JSONObject)field(chat,"session")).put("pending",true);
            method(chat,"save").invoke(chat);method(chat,"refreshRecovery").invoke(chat);method(chat,"updateControls").invoke(chat);return null;});
        Object saved=method(store,"load",String.class).invoke(store,id);
        require(saved!=null&&question.equals(field(saved,"userText"))&&((Integer)field(saved,"completedTools"))==1,"real checkpoint loaded with exact chat and actual receipt");return result;
    }
    private void setDraft(Object chat,String text)throws Exception{ui(()->{((EditText)field(chat,"input")).setText(text);return null;});}
    private static String draft(Object chat)throws Exception{return((EditText)field(chat,"input")).getText().toString();}
    private static String savedDraft(SharedPreferences chats,String id)throws Exception{return new JSONObject(chats.getString("chat:"+id,"{}")).optString("draft");}
    private static Set<String> chatIds(SharedPreferences chats)throws Exception{Set<String> ids=new LinkedHashSet<>();JSONArray index=new JSONArray(chats.getString("index","[]"));for(int i=0;i<index.length();i++)ids.add(index.optString(i));return ids;}
    private void openCenter()throws Exception{clickDescription("更多操作",false);clickDescription("打开手机任务中心",false);awaitNode("手机任务中心",false,false);awaitNode("刷新",false,false);}
    private void closeCenterIfShowing()throws Exception{if(find(getUiAutomation().getRootInActiveWindow(),"手机任务中心",false,false)!=null)click("关闭");}
    private void quiet(ServerSocket watcher,String phase)throws Exception{
        try(Socket unexpected=watcher.accept()){throw new IllegalStateException("unexpected model connection during "+phase);}
        catch(SocketTimeoutException expected){require(true,"zero model connections during "+phase);}
    }
    private void awaitState(Callable<Boolean> condition,String why)throws Exception{long end=SystemClock.elapsedRealtime()+10000;do{if(ui(condition))return;SystemClock.sleep(60);}while(SystemClock.elapsedRealtime()<end);throw new IllegalStateException("state deadline: "+why);}
    private void click(String label)throws Exception{clickNode(awaitNode(label,false,false),label);}
    private void clickDescription(String label,boolean prefix)throws Exception{clickNode(awaitNode(label,true,prefix),label);}
    private void clickNode(AccessibilityNodeInfo node,String label)throws Exception{while(node!=null&&!node.isClickable())node=node.getParent();require(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"click "+label);waitForIdleSync();SystemClock.sleep(120);}
    private AccessibilityNodeInfo awaitNode(String label,boolean description,boolean prefix)throws Exception{
        long end=SystemClock.elapsedRealtime()+5000;do{AccessibilityNodeInfo node=find(getUiAutomation().getRootInActiveWindow(),label,description,prefix);if(node!=null)return node;SystemClock.sleep(70);}while(SystemClock.elapsedRealtime()<end);throw new IllegalStateException("UI label not found: "+label);
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label,boolean description,boolean prefix){
        if(root==null)return null;CharSequence raw=description?root.getContentDescription():root.getText();
        if(raw!=null&&(prefix?raw.toString().startsWith(label):label.contentEquals(raw)))return root;
        for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo child=find(root.getChild(i),label,description,prefix);if(child!=null)return child;}return null;
    }
    private <T>T ui(Callable<T> action)throws Exception{AtomicReference<T> result=new AtomicReference<>();AtomicReference<Exception> failed=new AtomicReference<>();runOnMainSync(()->{try{result.set(action.call());}catch(Exception error){failed.set(error);}});if(failed.get()!=null)throw failed.get();return result.get();}
    private static Object field(Object value,String name)throws Exception{Field field=value.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(value);}
    private static Method method(Object value,String name,Class<?>...arguments)throws Exception{Method method=value.getClass().getDeclaredMethod(name,arguments);method.setAccessible(true);return method;}
    private void require(boolean value,String why){assertions++;if(!value)throw new IllegalStateException(why);}
}
