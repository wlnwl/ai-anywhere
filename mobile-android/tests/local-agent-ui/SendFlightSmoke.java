package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Button;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercises the installed APK's actual phone-agent composer without a relay or model call. */
public final class SendFlightSmoke extends Instrumentation {
    private boolean bubblesOnly;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        bubblesOnly = args != null && "true".equals(args.getString("bubblesOnly"));
        start();
    }
    private Object chat;
    private Button send;
    private EditText input;
    private final int[] center = new int[2];
    private long down;

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            check(java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("x86_64"),
                    "use an isolated Android emulator");
            Activity activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(
                    "local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            check(!(Boolean)field(activity,"ready"),"test requires a disconnected computer");
            chat=field(activity,"localAgentUi");
            ui(() -> { call(chat,"open"); call(chat,"newChat"); return null; });
            waitForIdleSync();
            verifyBubbleLayout(result);
            if (bubblesOnly) {
                result.putString("result", "PASS: compact bubbles, inline receipts and wrapped text");
                finish(Activity.RESULT_OK, result);
                return;
            }
            send=(Button)field(chat,"send"); input=(EditText)field(chat,"input");
            ui(() -> { input.setText(""); send.getLocationOnScreen(center);
                center[0]+=send.getWidth()/2; center[1]+=send.getHeight()/2; return null; });
            int before=users(); gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_UP,0);
            check(users()==before,"disabled button started a send");
            ui(() -> { input.setText("/手机自检"); return null; });
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_MOVE,-65);
            SystemClock.sleep(160); gesture(MotionEvent.ACTION_CANCEL,-65);
            check(users()==before && "/手机自检".contentEquals(input.getText()),"cancel consumed the draft");
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_MOVE,-65);
            SystemClock.sleep(160); gesture(MotionEvent.ACTION_UP,-65);
            SystemClock.sleep(130); capture("flight");
            long until=SystemClock.uptimeMillis()+5000;
            while(!hasReceived() && SystemClock.uptimeMillis()<until)SystemClock.sleep(30);
            check(hasReceived(),"local completion should mark the outgoing bubble");
            boolean reduced=Settings.Global.getFloat(activity.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;
            check(ui(() -> (Boolean)field(send,"reduced"))==reduced,"motion did not follow system preference");
            SystemClock.sleep(720); capture("confirmed");
            check(users()==before+1 && input.length()==0,"drag should submit exactly one message");
            ui(() -> { input.setText("/手机自检"); return null; });
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_UP,0);
            SystemClock.sleep(240); check(users()==before+2,"tap should submit exactly one message");
            verifyRoundFeedback();
            verifyAssistantReceipts(activity);
            verifyRoomReceipts(activity);
            verifyRoomToolApprovals(activity);
            verifyAgyQuota(activity);
            result.putString("result","PASS: single and double anchored to own bubbles, refresh, foreign and partial receipts, model rounds, work/idle, click, drag, cancel, reduced="+reduced);
            finish(Activity.RESULT_OK,result);
        } catch(Throwable e) { result.putString("failure",android.util.Log.getStackTraceString(e)); finish(Activity.RESULT_CANCELED,result); }
    }
    private void verifyBubbleLayout(Bundle result) throws Exception {
        Object previous = field(chat, "transcript");
        ViewGroup rows = (ViewGroup) field(chat, "rows");
        JSONArray sample = new JSONArray()
                .put(new JSONObject().put("role", "user").put("text", "你好"))
                .put(new JSONObject().put("role", "assistant").put("text", "你好！"))
                .put(new JSONObject().put("role", "user").put("text", "你好").put("sentAt", 1).put("receivedAt", 2))
                .put(new JSONObject().put("role", "assistant").put("text", "你好！有什么可以帮你？"));
        try {
            ui(() -> { set(chat, "transcript", sample); call(chat, "render"); return null; });
            captureBubbles(rows, "bubbles");
            ui(() -> {
                int width = rows.getWidth();
                View old = rows.getChildAt(0), reply = rows.getChildAt(1), sent = rows.getChildAt(2);
                result.putString("widths", width + "," + old.getWidth() + "," + reply.getWidth() + "," + sent.getWidth());
                check(width > 0 && old.getWidth() < width / 2 && sent.getWidth() < width / 2, "short sent bubble fills row");
                check(old.getRight() == width && sent.getRight() == width, "sent bubble not end aligned");
                check(reply.getLeft() == 0 && reply.getWidth() < width / 2, "short reply not compact");
                check(findReceipt(old, "已发出") == null && findReceipt(old, "对方已收到") == null, "invented receipt");
                checkInline(sent, "你好", "对方已收到");
                return null;
            });
            String attachment = "请检查附件中的修订记录，按日期列出每项变更并标出需要复核的条目。\n"
                    + "【已附加 PDF 项目进度及验收报告.pdf，附件不保存到聊天记录】";
            ui(() -> {
                sample.put(new JSONObject().put("role", "user").put("text", attachment).put("sentAt", 1));
                call(chat, "render");
                return null;
            });
            captureBubbles(rows, "bubbles-long");
            ui(() -> {
                View last = rows.getChildAt(4);
                TextView text = (TextView) findText(last, attachment);
                result.putString("wrapped", last.getWidth() + "," + text.getLineCount());
                check(last.getRight() == rows.getWidth() && last.getWidth() <= Math.round(rows.getWidth() * .8f),
                        "long message exceeds the chat width limit");
                check(text.isTextSelectable() && text.getLineCount() > 1 && text.getLayout().getHeight() <= text.getHeight(),
                        "wrapped text clipped or not selectable");
                check(last.getBottom() < rows.getHeight(), "bubble touches the composer");
                checkInline(last, attachment, "已发出");
                return null;
            });
        } finally {
            ui(() -> { set(chat, "transcript", previous); call(chat, "render"); return null; });
            waitForIdleSync();
        }
    }

    private void captureBubbles(View rows, String name) throws Exception {
        waitForIdleSync();
        // An idle main thread can still have the previous frame on screen.
        CountDownLatch drawn = new CountDownLatch(1);
        View scroll = (View) rows.getParent();
        long fade = bubblesOnly ? scroll.getScrollBarDefaultDelayBeforeFade() + scroll.getScrollBarFadeDuration() : 0;
        rows.postOnAnimationDelayed(() -> rows.postOnAnimation(drawn::countDown), fade);
        check(drawn.await(4, TimeUnit.SECONDS), "chat frame not rendered");
        capture(name);
    }

    private static void checkInline(View bubble, String value, String label) {
        View text = findText(bubble, value), mark = findReceipt(bubble, label);
        check(text != null && mark != null && mark.getWidth() > 0, "missing text or receipt");
        int[] t = new int[2], m = new int[2], b = new int[2];
        text.getLocationInWindow(t); mark.getLocationInWindow(m); bubble.getLocationInWindow(b);
        check(m[0] >= t[0] + text.getWidth() && m[0] + mark.getWidth() <= b[0] + bubble.getWidth(),
                "receipt overlaps text or overflows bubble");
        TextView body = (TextView) text;
        int lastLine = t[1] + body.getLayout().getLineTop(body.getLineCount() - 1);
        check(m[1] + mark.getHeight() > lastLine && m[1] < t[1] + text.getHeight()
                && m[1] + mark.getHeight() <= b[1] + bubble.getHeight(), "receipt not beside final line");
    }

    private void verifyAssistantReceipts(Activity activity) throws Exception {
        Object assistant=field(activity,"assistantChats");
        ui(() -> {
            Method open=assistant.getClass().getDeclaredMethod("openChat", String.class, String.class);
            open.setAccessible(true); open.invoke(assistant,"qa-flight","QA assistant");
            return null;
        });
        waitForIdleSync();
        ui(() -> {
            Method remember=assistant.getClass().getDeclaredMethod("rememberTurn",JSONObject.class);
            Method render=assistant.getClass().getDeclaredMethod("render",boolean.class);
            remember.setAccessible(true); render.setAccessible(true);
            JSONObject turn=new JSONObject().put("clientMessageId","qa-assistant")
                    .put("text","收件状态测试").put("createdAt",System.currentTimeMillis()-60000);
            View list=(View)field(assistant,"messages");
            for(String state:new String[]{"pending","failed","pending","completed"}) {
                remember.invoke(assistant,turn.put("status",state));
                render.invoke(assistant,false);
                String mark=state.equals("completed")?"已完成":"已发出";
                check(findReceipt(list,mark)!=null,"expected assistant receipt: "+state);
            }
            remember.invoke(assistant,turn.put("status","failed").put("receivedAt",System.currentTimeMillis()));
            render.invoke(assistant,false);
            check(findReceipt(list,"对方已收到")!=null,"response failure revoked previous delivery");
            render.invoke(assistant,false);
            check(findReceipt(list,"对方已收到")!=null,"history refresh lost receipt");
            return null;
        });
        waitForIdleSync(); capture("assistant-received");
        ui(() -> {call(assistant,"closeChat");return null;});
    }

    private boolean hasReceived() throws Exception {
        return ui(()-> findReceipt((View)field(chat,"rows"),"对方已收到")!=null);
    }

    private static View findReceipt(View root,String label) {
        if (label.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())) return root;
        if(root instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++) {
                View node=findReceipt(group.getChildAt(i),label); if(node!=null)return node;
            }
        }
        return null;
    }

    private static View findText(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void verifyRoundFeedback() throws Exception {
        Object listener=ui(()->{
            set(chat,"running",true);
            call(chat,"updateControls");
            check((Boolean)field(field(chat,"composer"),"taskRunning"),"running task left the border idle");
            Method create=null;
            for(Method m:chat.getClass().getDeclaredMethods()) if(m.getName().equals("listener"))create=m;
            create.setAccessible(true);
            return create.invoke(chat,field(chat,"runId"),field(chat,"sessionId"),"",null,-1L,null,"");
        });
        Object beam=field(chat,"composer");
        boolean reduced=ui(()->(Boolean)field(beam,"reduced"));
        double before=ui(()->(Double)field(beam,"travelSeconds"));
        SystemClock.sleep(1100);
        if(reduced) check(before==ui(()->(Double)field(beam,"travelSeconds")),"reduced motion still animated the border");
        else check(ui(()->(Double)field(beam,"speed"))>.8,"busy border did not accelerate");
        Method status=listener.getClass().getDeclaredMethod("onStatus",String.class); status.setAccessible(true);
        for(String line:new String[]{"正在请求模型（第 1/6 轮）…","执行工具 1/6：测试工具","正在请求模型（第 2/6 轮）…"}) {
            status.invoke(listener,line); waitForIdleSync();
            ui(()->{
                TextView banner=(TextView)field(chat,"status");
                if(line.startsWith("执行"))check(banner.getVisibility()==View.VISIBLE&&line.contentEquals(banner.getText()),"tool feedback hidden");
                else check(banner.getVisibility()!=View.VISIBLE&&!((JSONArray)field(chat,"transcript")).toString().contains(line),"model round leaked");
                return null;
            });
        }
        ui(()->{set(chat,"running",false);call(chat,"updateControls");
            check(!(Boolean)field(field(chat,"composer"),"taskRunning"),"completed task left border running");return null;});
        SystemClock.sleep(900);
        if(!reduced) check(ui(()->(Double)field(beam,"speed"))<.55,"idle border did not slow down");
    }

    private void verifyRoomReceipts(Activity activity)throws Exception {
        Object room=field(activity,"researchRoom");
        ui(()->{
            set(room,"account","qa-owner");set(room,"ready",true);
            Method open=room.getClass().getDeclaredMethod("open",boolean.class);
            open.setAccessible(true);open.invoke(room,false);return null;
        });waitForIdleSync();
        ui(()->{
            set(room, "directory", new JSONObject().put("replyOptions",new JSONObject()));
            Method add=room.getClass().getDeclaredMethod("addDiscussionCard",JSONObject.class,java.util.List.class,java.util.Map.class);
            add.setAccessible(true);ViewGroup list=(ViewGroup)field(room,"transcript");
            JSONObject message=new JSONObject().put("id","fixture").put("text","多人会话回执")
                .put("authorName","演示成员").put("createdAt",1).put("targetDeviceIds",new JSONArray().put("agent-a").put("agent-b"));
            JSONObject task = new JSONObject().put("id","qa-task").put("targetDeviceId","agent-a")
                    .put("roomAgentName","QA Agent").put("status","running");
            for (String phase : new String[]{"foreign","sent","received","completed"}) {
                list.removeAllViews();
                boolean own = !"foreign".equals(phase);
                message.put("authorId",own ? "qa-owner" : "other");
                if ("received".equals(phase) || "completed".equals(phase)) message.put("receivedAt",1);
                if ("completed".equals(phase)) task.put("status","completed").put("result","已收到");
                add.invoke(room,message,java.util.Collections.singletonList(task),java.util.Collections.emptyMap());
                ViewGroup thread=(ViewGroup)list.getChildAt(0);
                check(thread.getChildCount()==2,"reply detached from its root message");
                android.widget.LinearLayout.LayoutParams post=(android.widget.LinearLayout.LayoutParams)thread.getChildAt(0).getLayoutParams();
                android.widget.LinearLayout.LayoutParams reply=(android.widget.LinearLayout.LayoutParams)thread.getChildAt(1).getLayoutParams();
                check(own ? post.getMarginStart()>0 && post.getMarginEnd()==0 : post.getMarginEnd()>0 && post.getMarginStart()==0,"message on wrong side");
                check(reply.getMarginStart()==0 && reply.getMarginEnd()>0,"agent reply on wrong side");
                View bubble = thread.getChildAt(0);
                if (!own) {
                    check(findReceipt(bubble,"已发出")==null && findReceipt(bubble,"对方已收到")==null
                            && findReceipt(bubble,"已完成")==null, "another user's message gained ticks");
                } else if ("completed".equals(phase)) {
                    check(findReceipt(bubble,"已完成")!=null, "completed room receipt missing");
                } else if ("received".equals(phase)) {
                    check(findReceipt(bubble,"对方已收到")!=null, "missing room receipt");
                } else {
                    check(findReceipt(bubble,"已发出")!=null && findReceipt(bubble,"对方已收到")==null,
                            "partial delivery gained double ticks");
                }
            }
            return null;
        });
        waitForIdleSync(); capture("room-received");
    }

    private void verifyAgyQuota(Activity activity)throws Exception {
        ui(()->{
            Object account=field(activity,"accounts");
            Method open=account.getClass().getDeclaredMethod("openQuota",String.class);
            open.setAccessible(true);open.invoke(account,"agy");
            JSONObject entry=new JSONObject().put("limitName","Gemini").put("primary",
                    new JSONObject().put("usedPercent",50.2).put("windowDurationMins",10080));
            JSONObject unknown=new JSONObject().put("limitName","Claude").put("unavailableReason","missing_window");
            set(account,"quotaLoaded",true);
            set(account,"quotaData",new JSONObject().put("rateLimitsByLimitId",new JSONObject().put("gemini",entry).put("unknown",unknown)));
            call(account,"renderQuota");
            ViewGroup panel=(ViewGroup)field(account,"quotaPanel");
            check(panel.getChildCount()==3,"unexpected quota rows");
            ViewGroup row=(ViewGroup)panel.getChildAt(1);
            check(row.getChildCount()==2 && row.getContentDescription().toString().contains("49.8%"),"missing percentage ring");
            check(panel.getChildAt(2) instanceof TextView && ((TextView)panel.getChildAt(2)).getText().toString().contains("没有数据"),"missing quota shown as a ring");
            return null;
        });
        waitForIdleSync();capture("agy-quota");
    }

    private void verifyRoomToolApprovals(Activity activity) throws Exception {
        Object room = field(activity, "researchRoom");
        ui(() -> {
            Method block = room.getClass().getDeclaredMethod("buildReplyBlock", JSONObject.class, int.class);
            block.setAccessible(true);
            JSONObject approval = new JSONObject().put("id", "room-approval").put("decision", JSONObject.NULL)
                    .put("summary", "Search public test documentation");
            JSONObject task = new JSONObject().put("id", "room-task").put("roomAgentName", "Tool agent")
                    .put("status", "running").put("approval", approval);
            set(room, "project", new JSONObject().put("id", "room-project"));
            set(room, "directory", new JSONObject().put("canApproveRoomTools", false));
            View member = (View) block.invoke(room, task, 0);
            check(findText(member, "等待团队所有者审批工具调用") != null, "member cannot see pending tool approval");
            check(findText(member, "允许一次") == null && findText(member, "拒绝") == null
                    && findText(member, approval.getString("summary")) == null, "approval controls or details leaked to member");
            set(room, "directory", new JSONObject().put("canApproveRoomTools", true));
            View owner = (View) block.invoke(room, task, 0);
            check(findText(owner, "允许一次") instanceof Button && findText(owner, "拒绝") instanceof Button
                    && findText(owner, approval.getString("summary")) != null, "owner tool actions missing");
            task.put("status", "failed").put("result", "collab_room_tool_denied");
            View denied = (View) block.invoke(room, task, 0);
            check(findText(denied, "回复失败 · 工具调用未获批准，本轮没有生成回复") != null,
                    "tool denial displayed as an opaque reply");
            check(findText(denied, "允许一次") == null, "finished approval remained actionable");
            task.put("result", "collab_room_no_final_reply");
            View emptyReply = (View) block.invoke(room, task, 0);
            check(findText(emptyReply, "回复失败 · 助手已结束本轮，但没有生成回复正文") != null,
                    "empty reply did not show a helpful failure");
            return null;
        });
    }

    private static void set(Object owner,String name,Object value)throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }

    private int users() throws Exception {
        return ui(() -> { JSONArray rows=(JSONArray)field(chat,"transcript"); int n=0;
            for(int i=0;i<rows.length();i++)if("user".equals(rows.getJSONObject(i).optString("role")))n++; return n; });
    }
    private void gesture(int action,int offset) {
        if(action==MotionEvent.ACTION_DOWN)down=SystemClock.uptimeMillis();
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,center[0]+offset,center[1],0);
        sendPointerSync(e);e.recycle();
    }
    private void capture(String name) throws Exception {
        Bitmap screen=getUiAutomation().takeScreenshot();
        check(screen!=null,"screenshot unavailable");
        File out=new File(getTargetContext().getExternalFilesDir(null),"send-flight-qa");out.mkdirs();
        try(FileOutputStream f=new FileOutputStream(new File(out,name+".png"))) {screen.compress(Bitmap.CompressFormat.PNG,100,f);}
        screen.recycle();
    }
    private <T>T ui(Callable<T> action)throws Exception {FutureTask<T> f=new FutureTask<>(action);runOnMainSync(f);return f.get();}
    private static Object field(Object owner,String name)throws Exception {Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
    private static void call(Object owner,String name)throws Exception {Method m=owner.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(owner);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
