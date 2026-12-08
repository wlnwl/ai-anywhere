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

public final class LocalAgentLifecycleTest {
    private static int checks;
    private static void check(boolean value,String why) { if(!value)throw new AssertionError(why); checks++; }
    public static void main(String[] args) throws Exception {
        documentNormalAndLimits(); documentCancellation(); foregroundReplies(); clockCancellation(); calendarBoundaries();
        System.out.println("LocalAgentLifecycleTest: "+checks+" checks passed");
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
