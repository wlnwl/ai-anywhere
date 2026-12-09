package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalAgentFolderSmoke extends Instrumentation {
    private Object tools, token;
    private Method execute;
    private String stage = "guard";
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("Android SDK") || Build.MODEL.contains("sdk_gphone"), "isolated emulator required");
            Activity app = startActivitySync(new Intent().setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Object chat = get(app,"localAgentUi");
            tools = get(chat,"tools");
            Class<?> type = app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
            token = Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},
                    (proxy,method,args)->method.getName().equals("isCancelled")?false:null);
            execute = tools.getClass().getDeclaredMethod("execute",String.class,JSONObject.class,type);
            execute.setAccessible(true);
            Method begin = tools.getClass().getDeclaredMethod("beginTurn",String.class);
            begin.setAccessible(true); begin.invoke(tools,"查看我选的日志文件夹");
            FutureTask<String> selecting = new FutureTask<>(()->call("choose_document_folder",new JSONObject()));
            new Thread(selecting,"qa-folder-picker").start();
            stage = "app_consent"; click("继续");
            stage = "android_picker_drawer"; click("show roots","open navigation drawer","显示根目录");
            stage = "qa_provider"; click(FolderProvider.TITLE);
            stage = "open_fixture_folder"; click("logs");
            stage = "system_tree_grant"; click("use this folder","使用此文件夹","使用此文件夹位置"); click("allow","允许");
            stage = "android_provider_listing";
            JSONObject first = new JSONObject(selecting.get(12,TimeUnit.SECONDS));
            String folder=first.getString("folder"), nested=find(first,"nested"), binary=find(first,"binary.bin");
            require(first.getJSONArray("entries").length()==16,"first directory page");
            JSONObject second = new JSONObject(call("list_folder_entries",args("folder",folder,first.getString("next_offset"))));
            require(second.getJSONArray("entries").length()==4 && second.isNull("next_offset"),"second directory page");
            String bad=call("read_folder_text",args("file",binary,"0"));
            require(bad.contains("不是文本"),"non-text rejected");
            String outside=call("list_folder_entries",args("folder","../../root","0"));
            require(outside.contains("编号无效"),"free-form paths rejected");
            JSONObject child=new JSONObject(call("list_folder_entries",args("folder",nested,"0")));
            String doc=find(child,"example.log");
            stage="two_utf8_pages";
            JSONObject p1=new JSONObject(call("read_folder_text",args("file",doc,"0")));
            JSONObject p2=new JSONObject(call("read_folder_text",args("file",doc,p1.getString("next_offset"))));
            require(FolderProvider.BODY.equals(p1.getString("text")+p2.getString("text")) && p2.isNull("next_offset"),"UTF-8 pages must reproduce exact text");
            stage="literal_search_nested";
            JSONObject exact=new JSONObject(call("search_folder_text",search(nested,"[a+b]","0")));
            JSONArray hits=exact.getJSONArray("matches");
            require(exact.getBoolean("complete") && !exact.getBoolean("partial") && exact.isNull("next_cursor"),"one small nested folder has complete search coverage");
            require(hits.length()==1 && hits.getJSONObject(0).getString("file").equals(doc)
                    && hits.getJSONObject(0).getString("name").equals("example.log") && hits.getJSONObject(0).getInt("line")==3
                    && hits.getJSONObject(0).getString("text").contains("[a+b]"),"literal hit reports exact existing handle, filename, CRLF line and snippet");
            require(call("search_folder_text",search("../../root","[a+b]","0")).contains("编号无效"),"search cannot accept a free-form path");
            stage="recursive_search_pages";
            JSONObject page=new JSONObject(call("search_folder_text",search(folder,"[a+b]","0")));
            require(!page.isNull("next_cursor"),"large folder search requires explicit continuation");
            require(call("search_folder_text",search(folder,"changed keyword",page.getString("next_cursor"))).contains("游标无效"),"search cursor is bound to its keyword");
            int pages=0,total=0;boolean limitedFile=false,invalidUtf8=false,unreadable=false;
            while(true) {
                pages++;total+=page.getJSONArray("matches").length();
                require(page.getInt("files_this_page")<=8 && page.getInt("entries_this_page")<=64 && page.getInt("bytes_read_this_page")<=8*65537 && page.getJSONArray("matches").length()<=20,"each real provider page obeys file, byte, entry and output bounds");
                JSONArray issues=page.getJSONArray("issues");
                for(int i=0;i<issues.length();i++) {
                    String reason=issues.getJSONObject(i).getString("reason");
                    limitedFile|=reason.equals("file_prefix_only");invalidUtf8|=reason.equals("not_utf8");unreadable|=reason.equals("unreadable_or_binary");
                }
                if(page.isNull("next_cursor"))break;
                String cursor=page.getString("next_cursor");
                page=new JSONObject(call("search_folder_text",search(folder,"[a+b]",cursor)));
                require(call("search_folder_text",search(folder,"[a+b]",cursor)).contains("游标无效"),"a consumed cursor cannot repeat a page");
                require(pages<6,"bounded fixture search finishes");
            }
            require(pages==3 && total==1 && page.getInt("files_examined_total")==19,"recursive search reaches nested file once across three pages");
            require(limitedFile && invalidUtf8 && unreadable && page.getBoolean("partial") && !page.getBoolean("complete"),"terminal page retains honest partial coverage after unreadable or truncated files");
            stage="search_output_limit";
            JSONObject limit=new JSONObject(call("search_folder_text",search(folder,"LIMIT_MARK","0")));
            require(limit.getJSONArray("matches").length()==20 && limit.getInt("matches_omitted")==15 && limit.getBoolean("partial"),"real file with many matches explicitly reports omitted output");
            for(int i=0;i<limit.getJSONArray("matches").length();i++)require(limit.getJSONArray("matches").getJSONObject(i).getString("text").length()<=160,"snippet character bound");
            begin.invoke(tools,"新的提问");
            require(call("read_folder_text",args("file",doc,"0")).contains("还没有文件夹"),"next turn cannot reuse a handle");
            require(call("search_folder_text",search(folder,"[a+b]","0")).contains("还没有文件夹"),"next turn cannot search with the previous tree grant");
            report.putBoolean("system_tree_picker",true);report.putInt("listed_files_and_folders",20);
            report.putBoolean("utf8_pages_exact",true);report.putBoolean("next_turn_unselected",true);report.putBoolean("ok",true);
            report.putInt("recursive_search_pages",pages);report.putBoolean("literal_line_and_handle",true);report.putBoolean("bounded_partial_coverage",true);
        } catch (Throwable error) {report.putBoolean("ok",false);report.putString("stage",stage);report.putString("error",String.valueOf(error));}
        finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private static JSONObject args(String key,String id,String offset) throws Exception {
        return new JSONObject().put(key,id).put("offset",offset);
    }
    private static JSONObject search(String folder,String keyword,String cursor)throws Exception{return new JSONObject().put("folder",folder).put("keyword",keyword).put("cursor",cursor);}
    private String call(String name,JSONObject args) throws Exception {return (String)execute.invoke(tools,name,args,token);}
    private static String find(JSONObject dir,String name) throws Exception {
        JSONArray entries=dir.getJSONArray("entries");
        for(int i=0;i<entries.length();i++){JSONObject row=entries.getJSONObject(i);if(name.equals(row.getString("name")))return row.getString("id");}
        throw new IllegalStateException("missing fixture entry "+name);
    }
    private static Object get(Object target,String name) throws Exception {
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private void click(String... labels) {
        long deadline=SystemClock.elapsedRealtime()+9000;
        do {
            if(clickNode(getUiAutomation().getRootInActiveWindow(),labels))return;
            SystemClock.sleep(80);
        } while(SystemClock.elapsedRealtime()<deadline);
        throw new IllegalStateException("missing control "+labels[0]);
    }
    private static boolean clickNode(AccessibilityNodeInfo node,String[] labels) {
        if(node==null)return false;
        for(String label:labels) if(label.equalsIgnoreCase(String.valueOf(node.getText()))||label.equalsIgnoreCase(String.valueOf(node.getContentDescription()))) {
            // DocumentsUI can retain the same provider name in a covered breadcrumb and the drawer.
            // A non-actionable match must not hide the actual, clickable drawer entry.
            AccessibilityNodeInfo hit=node;
            while(hit!=null){if(hit.isVisibleToUser()&&hit.isClickable()&&hit.isEnabled()&&hit.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;hit=hit.getParent();}
        }
        for(int i=0;i<node.getChildCount();i++)if(clickNode(node.getChild(i),labels))return true;
        return false;
    }
    private static void require(boolean okay,String reason){if(!okay)throw new IllegalStateException(reason);}
}
