package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalAgentLifecycleTest {
    private static int checks;
    private static void check(boolean value,String why) { if(!value)throw new AssertionError(why); checks++; }
    public static void main(String[] args) throws Exception {
        documentNormalAndLimits(); documentCancellation(); foregroundReplies(); clockCancellation(); calendarBoundaries(); historyTurnBoundaries(); performanceCancellation(); shellQueryConsent();
        System.out.println("LocalAgentLifecycleTest: "+checks+" checks passed");
    }
    private static void shellQueryConsent() throws Exception {
        DiagnosticPipeline model = DiagnosticPipeline.parse("getprop ro.product.model");
        DiagnosticPipeline screenSize = DiagnosticPipeline.parse("wm size");
        check(DiagnosticPipeline.toolHelp().length() <= 1024, "the shell function description fits OpenAI-compatible tool schemas");
        check(LocalAgentUi.nativeKind("查看这台手机的型号，用 Shell 查询") == null, "a request for Shell is not answered by the offline device summary");
        LocalAgentTools.DiagnosticTurn ordinary = new LocalAgentTools.DiagnosticTurn("请用手机 Shell 执行 getprop ro.product.model", "Codex");
        check(!ordinary.mayRunWithoutPrompt(model, false), "a model-selected shell read in ordinary chat requires phone approval");
        check(!ordinary.mayRunWithoutPrompt(screenSize, true), "remembered root does not authorize ordinary chat reads");
        LocalAgentTools.DiagnosticTurn requested = new LocalAgentTools.DiagnosticTurn("/排查 查看屏幕尺寸", "agy");
        check(requested.mayRunWithoutPrompt(model, false), "requested diagnostic permits non-root read");
        check(!requested.mayRunWithoutPrompt(screenSize, false) && requested.mayRunWithoutPrompt(screenSize, true),
                "requested root diagnostic retains the saved device consent");
        requested.stopped = true;
        check(!requested.mayRunWithoutPrompt(model, true), "cancelled diagnosis cannot silently run a later command");
        LocalAgentTools tools = new LocalAgentTools(null);
        field(LocalAgentTools.class, "diagnostic").set(tools, ordinary);
        check(tools.definitions().toString().contains("read_diagnostic_query"), "ordinary chat advertises the real on-device tool");
        String refused = tools.execute("read_diagnostic_query", new JSONObject().put("query", "getprop ro.product.model").put("root", true), new Cancel());
        check(refused.startsWith("查询未执行"), "model cannot set its own shell privilege");
    }
    private static void performanceCancellation() throws Exception {
        LocalAgentTools.readinessArguments(new JSONObject());
        check(LocalAgentCheckpoint.readOnly("read_agent_readiness"), "readiness is read-only for interrupted-task recovery");
        for (JSONObject args : new JSONObject[]{new JSONObject().put("root", true), new JSONObject().put("test_mika", true), new JSONObject().put("package", "other.app")}) {
            boolean rejected = false; try { LocalAgentTools.readinessArguments(args); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "readiness tool cannot request elevation, network verification or another app scope");
        }
        check(LocalAgentTools.fileTarget(new JSONObject().put("package", "sample.receiver")).equals("sample.receiver"), "file tools accept only a target package, not a file chosen by the model");
        for (JSONObject args : new JSONObject[]{new JSONObject(), new JSONObject().put("package", 7), new JSONObject().put("package", "sample.receiver").put("uri", "content://private/file"), new JSONObject().put("package", "sample.receiver").put("profile", "work")}) {
            boolean rejected = false; try { LocalAgentTools.fileTarget(args); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "model-supplied file source or cross-profile override is rejected before picker");
        }
        for (String focus : LocalAgentToolCatalog.PERFORMANCE_FOCUS)
            check(focus.equals(LocalAgentTools.performanceFocus(new JSONObject().put("focus", focus))), "performance focus uses exact known values");
        for (JSONObject args : new JSONObject[]{new JSONObject(), new JSONObject().put("focus", 1), new JSONObject().put("focus", "cpu"), new JSONObject().put("focus", "memory").put("duration", "999")}) {
            boolean rejected = false;
            try { LocalAgentTools.performanceFocus(args); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "invalid scope or extra sampling parameters are rejected before collection");
        }
        Cancel stopped = new Cancel(); stopped.cancel(); boolean[] sampled = {false};
        try { LocalAgentTools.performanceTrend(stopped, () -> { sampled[0] = true; return new PhoneChatDiagnostics.Result("late", false); }); throw new AssertionError("cancelled sample accepted"); }
        catch (InterruptedIOException expected) { check(!sampled[0], "already cancelled tool never starts sampling"); }
        Cancel cancel = new Cancel(); CountDownLatch entered = new CountDownLatch(1); AtomicReference<Throwable> result = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { LocalAgentTools.performanceTrend(cancel, () -> { entered.countDown(); Thread.sleep(30000); return new PhoneChatDiagnostics.Result("unexpected", false); }); }
            catch (Throwable error) { result.set(error); }
        });
        worker.start(); check(entered.await(2, TimeUnit.SECONDS), "sampling started on a real worker"); cancel.cancel(); worker.join(2000);
        check(!worker.isAlive() && result.get() instanceof InterruptedException, "tool cancellation interrupts a real sample wait promptly");
        Cancel complete = new Cancel();
        check(LocalAgentTools.performanceTrend(complete, () -> new PhoneChatDiagnostics.Result("actual first/second sample", true)).equals("actual first/second sample"), "complete partial receipt is preserved verbatim");
        complete.cancel(); check(!Thread.currentThread().isInterrupted(), "completed tool removes its thread interrupt callback");
        Cancel late = new Cancel();
        try { LocalAgentTools.performanceTrend(late, () -> { late.cancel(); return new PhoneChatDiagnostics.Result("late", false); }); throw new AssertionError("late sample accepted"); }
        catch (InterruptedIOException expected) { check(true, "cancellation between sample and delivery suppresses the receipt"); }
        finally { Thread.interrupted(); }
    }
    private static void historyTurnBoundaries() throws Exception {
        JSONArray source = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "SYSTEM_PRIVATE"))
                .put(new JSONObject().put("role", "user").put("content", "chat A question"))
                .put(new JSONObject().put("role", "assistant").put("content", "chat A answer")
                        .put("_localGemini", new JSONObject().put("private", "OPAQUE_PRIVATE")));
        FakeTools delegate = new FakeTools();
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(source);
        LocalAgentTools.TurnTools first = new LocalAgentTools.TurnTools(delegate, snapshot);
        check(first.definitions().length() == 2, "only suitable bound history adds a tool");
        check(first.definitions().getJSONObject(1).getJSONObject("function").getString("name").equals("history_read"), "exact history tool registered");
        first.definitions().put(new JSONObject().put("unexpected", true));
        delegate.catalog.put(new JSONObject().put("late", true));
        check(first.definitions().length() == 2, "callers and later shared tool definitions cannot mutate this turn");
        source.getJSONObject(1).put("content", "chat B changed source");
        JSONObject read = new JSONObject().put("turn", "1").put("offset", "0");
        String result = first.execute("history_read", read, new Cancel());
        check(result.contains("chat A question") && result.contains("chat A answer"), "bound snapshot keeps original authorized text");
        check(!result.contains("chat B") && !result.contains("SYSTEM_PRIVATE") && !result.contains("OPAQUE_PRIVATE"), "snapshot neither follows mutable JSON nor reads hidden fields");
        check(new JSONObject(result).getBoolean("historical"), "tool result explicitly identifies historical text");
        check(delegate.executions == 0, "history never delegates to device tools");
        check(first.execute("read_clock", new JSONObject(), new Cancel()).equals("clock result") && delegate.executions == 1, "normal device tool path preserved");

        for (JSONObject invalid : new JSONObject[]{new JSONObject(), new JSONObject().put("turn", 1).put("offset", "0"),
                new JSONObject().put("turn", "").put("offset", 0), new JSONObject().put("turn", "").put("offset", "0").put("chat", "other")}) {
            boolean rejected = false;
            try { first.execute("history_read", invalid, new Cancel()); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "history arguments cannot supply another scope or use ambiguous types");
        }
        LocalAgentTools.TurnTools empty = new LocalAgentTools.TurnTools(new FakeTools(), LocalAgentHistoryRead.capture(new JSONArray()));
        check(empty.definitions().length() == 1, "empty history is not advertised");
        boolean denied = false;
        try { empty.execute("history_read", read, new Cancel()); } catch (IllegalArgumentException expected) { denied = true; }
        check(denied, "unadvertised history cannot be requested manually");
        LocalAgentTools.TurnTools missing = new LocalAgentTools.TurnTools(new FakeTools(), null);
        check(missing.definitions().length() == 1, "legacy or absent snapshot exposes no history");
        for (String name : new String[]{"list_mika_tasks", "read_mika_task"}) {
            boolean archiveDenied = false;
            try { missing.execute(name, new JSONObject(), new Cancel()); }
            catch (IllegalArgumentException expected) { archiveDenied = true; }
            check(archiveDenied, "removed external task tools rejected before device delegation");
        }

        first.close(); // beginTurn/endTurn close the previous runner's dispatcher.
        LocalAgentTools.TurnTools second = new LocalAgentTools.TurnTools(new FakeTools(), LocalAgentHistoryRead.capture(source));
        check(first.definitions().length() == 0, "closed turn advertises no tools");
        for (String name : new String[]{"history_read", "read_clock"}) {
            boolean closed = false;
            try { first.execute(name, read, new Cancel()); } catch (InterruptedIOException expected) { closed = true; }
            check(closed, "old dispatcher cannot read a new chat or execute a later tool");
        }
        check(second.execute("history_read", read, new Cancel()).contains("chat B changed source"), "new dispatcher independently binds its own permitted snapshot");
        check(delegate.executions == 1, "old dispatcher rejection occurs before device delegation");

        Cancel cancelled = new Cancel(); cancelled.cancel();
        boolean stopped = false;
        try { second.execute("history_read", read, cancelled); } catch (InterruptedIOException expected) { stopped = true; }
        check(stopped, "cancelled runner cannot read its snapshot");
        LocalAgentRunner.Cancellation during = new LocalAgentRunner.Cancellation() {
            int checks;
            public boolean isCancelled() { return checks >= 2; }
            public void throwIfCancelled() throws InterruptedIOException { if (++checks == 2) throw new InterruptedIOException("cancelled after read"); }
            public void onCancel(Runnable ignored) { }
        };
        stopped = false;
        try { second.execute("history_read", read, during); } catch (InterruptedIOException expected) { stopped = true; }
        check(stopped, "cancellation before delivery suppresses an already computed history result");

        FakeTools closing = new FakeTools();
        LocalAgentTools.TurnTools pending = new LocalAgentTools.TurnTools(closing, snapshot);
        closing.during = pending::close;
        check(pending.execute("read_clock", new JSONObject(), new Cancel()).equals("clock result") && closing.executions == 1,
                "known receipt from an already executing device tool remains available for checkpoint recovery");
        check(LocalAgentCheckpoint.readOnly("history_read"), "checkpoint never treats history lookup as a side effect");
    }
    private static final class FakeTools implements LocalAgentRunner.ToolDispatcher {
        final JSONArray catalog = new JSONArray(); int executions; Runnable during;
        FakeTools() throws Exception { catalog.put(LocalAgentToolCatalog.tool("read_clock", "clock", null, null)); }
        public JSONArray definitions() { return catalog; }
        public String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancel) {
            executions++; if (during != null) during.run(); return "clock result";
        }
    }
    private static void calendarBoundaries() throws Exception {
        check(LocalAgentCalendarUi.allDay(new org.json.JSONObject().put("all_day", true)), "native JSON all-day boolean accepted");
        check(!LocalAgentCalendarUi.allDay(new org.json.JSONObject().put("all_day", false)), "native JSON timed boolean accepted");
        check(LocalAgentCalendarUi.allDay(new org.json.JSONObject().put("all_day", "true")), "strict legacy true text remains compatible");
        check(!LocalAgentCalendarUi.allDay(new org.json.JSONObject().put("all_day", "false")), "strict legacy false text remains compatible");
        for (Object value : new Object[]{"TRUE", "1", 1, 0, "", org.json.JSONObject.NULL}) {
            boolean rejected = false;
            try { LocalAgentCalendarUi.allDay(new org.json.JSONObject().put("all_day", value)); }
            catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "ambiguous calendar all_day value rejected");
        }
        check(LocalAgentCheckpoint.readOnly("select_system_calendar") && LocalAgentCheckpoint.readOnly("read_calendar_events"), "calendar selection/read are recovery-safe reads");
        check(!LocalAgentCheckpoint.readOnly("create_calendar_event") && !LocalAgentCheckpoint.readOnly("reschedule_calendar_event"), "calendar writes keep checkpoint duplicate-effect protection");
    }
    private static void documentNormalAndLimits() throws Exception {
        byte[] text="用户选择的文字\nnext line".getBytes(StandardCharsets.UTF_8);
        check(LocalAgentTools.DocumentIo.read(new ByteArrayInputStream(text),new Cancel()).equals(new String(text,StandardCharsets.UTF_8)),"actual UTF-8 reader preserves text");
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        LocalAgentTools.DocumentIo.write(output,text,new Cancel());
        check(java.util.Arrays.equals(output.toByteArray(),text),"actual writer preserves selected document bytes");
        try { LocalAgentTools.DocumentIo.read(new ByteArrayInputStream(new byte[LocalAgentToolCatalog.TEXT_BYTES+1]),new Cancel()); throw new AssertionError("size limit"); }
        catch(IOException expected) { check(expected.getMessage().contains("16 KiB"),"bounded document read enforced"); }
        try { LocalAgentTools.DocumentIo.read(new ByteArrayInputStream(new byte[]{(byte)0xc0,(byte)0xaf}),new Cancel()); throw new AssertionError("invalid UTF-8"); }
        catch(java.nio.charset.CharacterCodingException expected) { check(true,"invalid UTF-8 is not silently changed"); }
    }
    private static void documentCancellation() throws Exception {
        Cancel before=new Cancel(); before.cancel();
        final int[] reads={0},writes={0};
        InputStream unopenedRead=new InputStream(){ public int read(){reads[0]++;return -1;} };
        try { LocalAgentTools.DocumentIo.read(unopenedRead,before); throw new AssertionError("cancelled read"); }
        catch(InterruptedIOException expected) { check(reads[0]==0,"cancellation after opening prevents first read"); }
        OutputStream unopenedWrite=new OutputStream(){public void write(int value){writes[0]++;}};
        try { LocalAgentTools.DocumentIo.write(unopenedWrite,new byte[]{1,2,3},before); throw new AssertionError("cancelled write"); }
        catch(InterruptedIOException expected) { check(writes[0]==0,"cancellation after opening prevents document write"); }

        BlockingInput input=new BlockingInput(); Cancel readCancel=new Cancel(); AtomicReference<Throwable> readFailure=new AtomicReference<>();
        Thread reader=new Thread(() -> { try { LocalAgentTools.DocumentIo.read(input,readCancel); } catch(Throwable error){readFailure.set(error);} });
        reader.start(); check(input.entered.await(2,TimeUnit.SECONDS),"blocking provider read entered");
        readCancel.cancel();
        check(input.closing.await(2,TimeUnit.SECONDS),"cancel closes actual provider input");
        check(reader.isAlive(),"cancel caller returns while slow close is on its own thread");
        input.allowClose.countDown(); reader.join(2000);
        check(!reader.isAlive() && readFailure.get() instanceof IOException,"close releases provider read and prevents success");

        BlockingOutput output=new BlockingOutput(); Cancel writeCancel=new Cancel(); AtomicReference<Throwable> writeFailure=new AtomicReference<>();
        Thread writer=new Thread(() -> {try{LocalAgentTools.DocumentIo.write(output,new byte[]{1,2},writeCancel);}catch(Throwable error){writeFailure.set(error);}});
        writer.start(); check(output.entered.await(2,TimeUnit.SECONDS),"blocking provider write entered");
        writeCancel.cancel(); writer.join(2000);
        check(!writer.isAlive() && output.closed && writeFailure.get() instanceof IOException,"cancel closes provider output and never reports saved");

        Cancel during=new Cancel();
        InputStream races=new InputStream(){public int read(){during.cancel();return 'x';}};
        try{LocalAgentTools.DocumentIo.read(races,during);throw new AssertionError("read result after cancel");}
        catch(InterruptedIOException expected){check(true,"data returned concurrently with cancellation is not delivered");}
    }
    private static void foregroundReplies() {
        Object owner=new Object(),other=new Object(); final int[] replies={0}; final String[] text={null};
        OrganizerAccessibility.ForegroundReply reply=new OrganizerAccessibility.ForegroundReply(owner,value->{replies[0]++;text[0]=value;});
        reply.deliver(owner,true); check(replies[0]==0,"resume before result does not release the task");
        reply.complete("confirmed clock tab");
        reply.deliver(owner,false); check(replies[0]==0,"startActivity return alone does not deliver while paused");
        reply.deliver(other,true); check(replies[0]==0,"another activity cannot consume original chat reply");
        reply.deliver(owner,true); check(replies[0]==1 && "confirmed clock tab".equals(text[0]),"original resumed activity receives exact result");
        reply.deliver(owner,true); check(replies[0]==1 && !reply.active(),"foreground reply is delivered once");

        Consumer<String> cancelled=value->replies[0]++;
        OrganizerAccessibility.ForegroundReply pending=new OrganizerAccessibility.ForegroundReply(owner,cancelled);
        pending.complete("timeout while still clock");
        check(!pending.cancel(value->{}) && pending.active(),"foreign cancellation does not consume request");
        check(pending.cancel(cancelled),"own callback can cancel before resume");
        pending.deliver(owner,true); check(replies[0]==1,"cancelled deferred reply never fires");
        OrganizerAccessibility.ForegroundReply reentry=new OrganizerAccessibility.ForegroundReply(owner,value->{});
        reentry.cancel(); reentry.complete("late success"); reentry.deliver(owner,true);
        check(!reentry.active() && !reentry.ready(),"late clock result cannot revive a cancelled request");
    }
    private static void clockCancellation() throws Exception {
        LocalAgentTools tools=new LocalAgentTools(null);
        Class<?> pendingType=Class.forName("local.ai.anywhere.LocalAgentTools$Pending");
        Constructor<?> constructor=pendingType.getDeclaredConstructor(String.class,LocalAgentRunner.Cancellation.class);constructor.setAccessible(true);
        Object pending=constructor.newInstance("use_clock_tab",new Cancel());
        final int[] callbacks={0}; Consumer<String> callback=value->callbacks[0]++;
        field(pendingType,"clockResult").set(pending,callback);
        field(LocalAgentTools.class,"pending").set(tools,pending);
        OrganizerAccessibility.ForegroundReply reply=new OrganizerAccessibility.ForegroundReply(new Object(),callback);
        field(OrganizerAccessibility.class,"awaiting").set(null,reply);
        Method finish=LocalAgentTools.class.getDeclaredMethod("finish",pendingType,boolean.class); finish.setAccessible(true);
        try {
            finish.invoke(tools,pending,false);
            check(callbacks[0]==0 && !reply.active(),"clock cancellation does not recurse through success callback");
            check(((CountDownLatch)field(pendingType,"done").get(pending)).getCount()==0,"clock cancellation releases waiting worker");
            check(field(LocalAgentTools.class,"pending").get(tools)==null,"cancel clears pending tool ownership");
            finish.invoke(tools,pending,true);
            check("已取消，操作未完成。".equals(field(pendingType,"message").get(pending)),"late finish cannot overwrite cancellation result");
        } finally { field(OrganizerAccessibility.class,"awaiting").set(null,null); }
    }
    private static Field field(Class<?> type,String name)throws Exception{Field result=type.getDeclaredField(name);result.setAccessible(true);return result;}
    private static final class Cancel implements LocalAgentRunner.Cancellation {
        private volatile boolean cancelled;
        private Runnable hook;
        public boolean isCancelled(){return cancelled;}
        public void throwIfCancelled()throws InterruptedIOException{if(cancelled)throw new InterruptedIOException("cancelled");}
        public void onCancel(Runnable value){boolean now;synchronized(this){now=cancelled;hook=now?null:value;}if(now&&value!=null)value.run();}
        void cancel(){Runnable value;synchronized(this){if(cancelled)return;cancelled=true;value=hook;hook=null;}if(value!=null)value.run();}
    }
    private static final class BlockingInput extends InputStream {
        final CountDownLatch entered=new CountDownLatch(1),closing=new CountDownLatch(1),allowClose=new CountDownLatch(1),closed=new CountDownLatch(1);
        public int read()throws IOException{entered.countDown();await(closed);throw new IOException("closed");}
        public void close(){closing.countDown();await(allowClose);closed.countDown();}
    }
    private static final class BlockingOutput extends OutputStream {
        final CountDownLatch entered=new CountDownLatch(1),released=new CountDownLatch(1);volatile boolean closed;
        public void write(int value)throws IOException{entered.countDown();await(released);throw new IOException("closed");}
        public void close(){closed=true;released.countDown();}
    }
    private static void await(CountDownLatch value){boolean done=false;while(!done)try{value.await();done=true;}catch(InterruptedException ignored){/* Simulates a provider that does not react to Thread.interrupt. */}}
}
