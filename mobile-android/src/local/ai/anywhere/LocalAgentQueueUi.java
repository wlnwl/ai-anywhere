package local.ai.anywhere;

import android.text.InputFilter;
import android.widget.EditText;
import android.view.View;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Explicit foreground queue controls. Persistence and durable claims belong to LocalAgentQueue. */
final class LocalAgentQueueUi {
    interface Host {
        String sessionId(); Object chatIdentity(); boolean visible(); boolean running(); boolean blocked(); boolean hasAttachment();
        String draft(); long draftRevision(); void clearDraft(long revision);
        List<String> skills(); List<String> memories(); Set<String> receipts(String session);
        boolean localText(String text); LocalAgentRunner.Config config() throws Exception;
        boolean startClaim(LocalAgentQueue.Claim claim);
        void notice(String text, boolean error); void changed();
    }
    private final MainActivity activity;
    private final LocalAgentQueue queue;
    private final Host host;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "local-agent-queue-io"); thread.setDaemon(true); return thread;
    });
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();
    private List<LocalAgentQueue.Item> items = Collections.emptyList();
    private String cachedSession = "";
    private LocalAgentQueue.Permit permit;
    private LocalAgentQueue.Claim active;
    private DialogUi.Sheet listSheet;
    private boolean busy;
    private long generation;

    LocalAgentQueueUi(MainActivity activity, LocalAgentQueue queue, Host host) { this.activity=activity; this.queue=queue; this.host=host; }
    boolean armed() { return permit!=null && queue.isArmed(permit) && permit.sessionId.equals(host.sessionId()); }
    boolean queueing() { return host.running() || armed() || (active!=null && active.item.sessionId.equals(host.sessionId())); }
    boolean hasItems() { return cachedSession.equals(host.sessionId()) && !items.isEmpty(); }
    String label() { return hasItems() ? "队列 · "+items.size() : "队列"; }
    void pause() { generation++; if(permit!=null)queue.pause(permit); permit=null; host.changed(); }
    void close() { pause(); for(DialogUi.Sheet sheet:new ArrayList<>(sheets))sheet.dismiss(); sheets.clear(); }
    void refresh() {
        String session=host.sessionId(); if(session.isEmpty())return;
        Object owner=host.chatIdentity(); Set<String> receipts=host.receipts(session);
        worker.execute(() -> {
            try {
                queue.reconcile(session,receipts); List<LocalAgentQueue.Item> loaded=queue.list(session);
                activity.syncHandler.post(() -> { if(owner!=host.chatIdentity() || !session.equals(host.sessionId()))return; items=loaded; cachedSession=session; host.changed(); });
            } catch(IOException error) { activity.syncHandler.post(() -> { if(owner==host.chatIdentity())host.notice("队列暂时无法读取，未自动执行。",true); }); }
        });
    }
    void open() {
        if(!host.visible())return;
        if(listSheet!=null)listSheet.dismiss();
        DialogUi.Sheet sheet=sheet("本机消息队列","只有点开始才按顺序处理纯文字消息。原模型和所选资料随每项保存；离开、停止或失败会暂停，返回不会自动继续。");
        listSheet=sheet;
        sheet.setPrimary(armed()?"暂停队列":"开始顺序执行",() -> { if(armed()){pause();open();}else start(sheet); });
        sheet.setSecondary("关闭",sheet::dismiss); sheet.show(); sheet.setBusy(true,"正在读取…");
        String session=host.sessionId(); Object owner=host.chatIdentity(); Set<String> receipts=host.receipts(session);
        worker.execute(() -> {
            try {
                queue.reconcile(session,receipts); List<LocalAgentQueue.Item> loaded=queue.list(session);
                activity.syncHandler.post(() -> {
                    if(!valid(sheet,session,owner))return; sheet.setBusy(false,null); items=loaded; cachedSession=session; host.changed();
                    sheet.content.addView(activity.popupUi.actionLink("添加待办消息","保存文字，当前草稿不会改变",() -> editor(sheet)));
                    if(loaded.isEmpty())sheet.content.addView(activity.popupUi.label("队列为空。可以添加接下来要处理的消息。"));
                    for(int i=0;i<loaded.size();i++) {
                        LocalAgentQueue.Item item=loaded.get(i); final int position=i;
                        String state=item.state==LocalAgentQueue.State.PENDING?"等待开始":item.state==LocalAgentQueue.State.CLAIMED?"已开始 · 不会自动重放":"已暂停 · 需要处理原任务";
                        View row=activity.popupUi.actionLink((i+1)+". "+preview(item.text),state+" · "+(item.provider.equals("LOCAL")?"手机本机查询":item.model),() -> detail(item,position,loaded.size(),sheet));
                        row.setContentDescription("队列第"+(i+1)+"项："+preview(item.text)); sheet.content.addView(row);
                    }
                    sheet.setPrimaryEnabled(!loaded.isEmpty() || armed());
                });
            } catch(IOException error) { showError(sheet,session,owner,error); }
        });
    }
    private void editor(DialogUi.Sheet parent) {
        DialogUi.Sheet edit=sheet("添加待办消息","仅加入当前对话的文字队列，不会立即执行。图片和 PDF 页仍留在当前草稿。");
        EditText text=activity.popupUi.field("输入接下来要处理的文字","",true);
        text.setMinLines(4); text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LocalAgentQueue.MAX_TEXT)}); edit.content.addView(text);
        edit.setPrimary("加入队列",() -> enqueue(text.getText().toString(),-1,edit,() -> { edit.dismiss();parent.dismiss();open(); }));
        edit.setSecondary("取消",edit::dismiss);edit.show();
    }
    void enqueueDraft() {
        if(host.hasAttachment()) { host.notice("队列只保存文字。请先发送或移除草稿中的图片。",false); return; }
        enqueue(host.draft(),host.draftRevision(),null,null);
    }
    private void enqueue(String original,long draftRevision,DialogUi.Sheet sheet,Runnable after) {
        if(busy || !host.visible())return; String text=original.trim();
        if(text.isEmpty()){if(sheet!=null)sheet.setError("请输入要加入队列的文字。");return;}
        if(PhoneWebSearch.recognizes(text)){String why="网页搜索需要你亲自发送，不加入自动打开外部应用的队列。原文字保留。";if(sheet!=null)sheet.setError(why);else host.notice(why,false);return;}
        if(PhoneMessageRequest.recognizes(text)){String why="通信应用发送需要你在当前输入框亲自提交，不加入自动执行队列。原文字保留。";if(sheet!=null)sheet.setError(why);else host.notice(why,false);return;}
        if(LocalAgentPhoneTask.goal(text)!=null){String why="手机任务快捷命令请在当前对话中确认，不从队列自动执行。目标已保留。";if(sheet!=null)sheet.setError(why);else host.notice(why,false);return;}
        LocalAgentFileQuery.Request fileRequest = LocalAgentFileQuery.parse(text);
        if(fileRequest != null && fileRequest.explicit){String why="文件快捷命令请在当前对话中亲自选取文件，不加入队列。";if(sheet!=null)sheet.setError(why);else host.notice(why,false);return;}
        LocalAgentRunner.Config configured;
        try {
            configured=host.localText(text)?null:host.config();
            if(configured==null && !host.localText(text))throw new IOException("请先配置模型；确定的手机状态查询可直接入队。");
        } catch(Exception error){if(sheet!=null)sheet.setError(error.getMessage());else host.notice("请先配置模型后再加入这条消息。",true);return;}
        String session=host.sessionId(); Object owner=host.chatIdentity();
        List<String> skills=host.skills(),memories=host.memories(); busy=true;if(sheet!=null)sheet.setBusy(true,"正在保存…");
        worker.execute(() -> {
            try {
                queue.enqueue(session,text,configured,skills,memories);
                activity.syncHandler.post(() -> {
                    busy=false;
                    if(owner!=host.chatIdentity() || !session.equals(host.sessionId()))return;
                    if(draftRevision>=0)host.clearDraft(draftRevision);
                    if(sheet!=null)sheet.setBusy(false,null);
                    refresh(); host.notice(armed()?"已加入队列，将按顺序处理。":"已加入队列，点开始后才会处理。",false);
                    if(after!=null && sheet.dialog.isShowing())after.run(); advance();
                });
            }catch(Exception error){activity.syncHandler.post(() -> {busy=false;if(owner!=host.chatIdentity())return;if(sheet!=null){sheet.setBusy(false,null);sheet.setError(failure(error));}else host.notice(failure(error),true);advance();});}
        });
    }
    private void detail(LocalAgentQueue.Item item,int position,int size,DialogUi.Sheet parent) {
        DialogUi.Sheet detail=sheet("队列消息",item.text);
        if(item.state==LocalAgentQueue.State.PENDING) {
            if(position>0)detail.content.addView(activity.popupUi.actionLink("上移","向前移动一项",() -> change(detail,parent,() -> queue.move(item,position-1))));
            if(position+1<size)detail.content.addView(activity.popupUi.actionLink("下移","向后移动一项",() -> change(detail,parent,() -> queue.move(item,position+1))));
        } else detail.content.addView(activity.popupUi.label("这项消息已经开始，不会再次自动领取。请先回到原对话核对或恢复结果；确认不需要后可移除队列项。"));
        detail.content.addView(activity.popupUi.actionLink("移除消息","只移除此队列项，不撤销已完成操作或删除聊天",() -> {
            if(item.state==LocalAgentQueue.State.PENDING){change(detail,parent,() -> queue.remove(item));return;}
            DialogUi.Sheet confirm=sheet("移除已开始的消息？","这不会撤销实际操作，也不会清除原任务的恢复记录。已开始项不会自动重新执行。");
            confirm.setPrimary("确认移除",() -> change(confirm,parent,() -> {queue.remove(item);activity.syncHandler.post(detail::dismiss);}));
            confirm.setSecondary("保留消息",confirm::dismiss);confirm.show();
        }));
        detail.setSecondary("返回队列",detail::dismiss);detail.show();
    }
    private interface Change { void run()throws IOException; }
    private void change(DialogUi.Sheet sheet,DialogUi.Sheet parent,Change operation) {
        if(busy)return; busy=true;sheet.setBusy(true,"正在保存…");String session=host.sessionId();Object owner=host.chatIdentity();
        worker.execute(() -> {
            try { operation.run(); activity.syncHandler.post(() -> {busy=false;if(!valid(sheet,session,owner))return;sheet.dismiss();parent.dismiss();open();refresh();advance();}); }
            catch(IOException error){activity.syncHandler.post(() -> {busy=false;if(valid(sheet,session,owner)){pause();sheet.setBusy(false,null);sheet.setError(failure(error));}});}
        });
    }
    private void start(DialogUi.Sheet sheet) {
        if(busy || !host.visible())return; busy=true;
        String session=host.sessionId();Object owner=host.chatIdentity();long expected=++generation;sheet.setBusy(true,"正在准备…");
        worker.execute(() -> {
            try {
                LocalAgentQueue.Permit started=queue.start(session);
                activity.syncHandler.post(() -> {
                    busy=false;
                    if(expected!=generation || !valid(sheet,session,owner) || !host.visible()){queue.pause(started);return;}
                    permit=started;sheet.dismiss();refresh();host.changed();host.notice(host.running()?"队列已启动，将等待当前任务结束。":"队列已启动。",false);advance();
                });
            }catch(IOException error){activity.syncHandler.post(() -> {busy=false;if(valid(sheet,session,owner)){sheet.setBusy(false,null);sheet.setError(failure(error));}});}
        });
    }
    void advance() {
        if(busy || !armed() || !host.visible() || host.running() || host.blocked() || active!=null)return;
        LocalAgentRunner.Config configured;
        try{configured=host.config();}catch(Exception error){pause();host.notice("模型凭据无法读取，队列已暂停。",true);return;}
        LocalAgentQueue.Permit authorized=permit;long expected=generation;String session=host.sessionId();Object owner=host.chatIdentity();busy=true;
        worker.execute(() -> {
            try {
                LocalAgentQueue.Claim claim=queue.claimNext(authorized,configured);
                activity.syncHandler.post(() -> {
                    busy=false;
                    if(claim==null){if(permit==authorized)permit=null;refresh();host.changed();return;}
                    if(expected!=generation || owner!=host.chatIdentity() || !session.equals(host.sessionId()) || !host.visible() || host.running() || host.blocked() || !queue.isArmed(authorized)) {
                        failed(claim,LocalAgentQueue.Reason.CANCELLED);return;
                    }
                    active=claim;refresh();
                    if(!host.startClaim(claim))failed(claim,LocalAgentQueue.Reason.FAILED);
                });
            }catch(IOException error){activity.syncHandler.post(() -> {busy=false;if(permit==authorized)permit=null;if(owner==host.chatIdentity()){host.notice(failure(error),true);refresh();host.changed();}});}
        });
    }
    void completed(LocalAgentQueue.Claim claim,String session) {
        Set<String> receipts=host.receipts(session);
        worker.execute(() -> {
            try {
                if(claim!=null)queue.complete(claim); else queue.reconcile(session,receipts);
                activity.syncHandler.post(() -> {if(active==claim)active=null;refresh();host.changed();advance();});
            }catch(IOException error){activity.syncHandler.post(() -> {if(active==claim)active=null;if(session.equals(host.sessionId())){pause();host.notice("结果已保存，队列确认暂未完成。下次打开会核对完成回执。",true);}refresh();advance();});}
        });
    }
    void failed(LocalAgentQueue.Claim claim,LocalAgentQueue.Reason reason) {
        if(claim==null || claim.item.sessionId.equals(host.sessionId()))pause();
        if(claim==null){refresh();return;}
        worker.execute(() -> {
            try{queue.block(claim,reason);}
            catch(IOException error){activity.syncHandler.post(() -> {if(claim.item.sessionId.equals(host.sessionId()))host.notice("队列已暂停，原领取记录已保留，请核对后处理。",true);});}
            finally{activity.syncHandler.post(() -> {if(active==claim)active=null;refresh();host.changed();advance();});}
        });
    }
    void recoveryReceipt(LocalAgentCheckpoint.Snapshot snapshot,Consumer<String> ready) {
        String session=host.sessionId();Object owner=host.chatIdentity();pause();
        worker.execute(() -> {
            try {
                String found="";for(LocalAgentQueue.Item item:queue.list(session))if(LocalAgentQueue.matchesCheckpoint(item,snapshot)){found=LocalAgentQueue.receipt(item);break;}
                final String receipt=found;activity.syncHandler.post(() -> {if(owner==host.chatIdentity() && session.equals(host.sessionId()))ready.accept(receipt);});
            }catch(IOException error){activity.syncHandler.post(() -> {if(owner==host.chatIdentity())host.notice("队列恢复关联暂时无法读取，未开始执行。",true);});}
        });
    }
    void deleteSession(String session,LocalAgentTaskCenter center,Consumer<Boolean> finished) {
        pause();
        // Serialize behind pending enqueue/ack operations, and reload each conditional item revision.
        worker.execute(() -> {
            boolean removed=false;
            try {
                if(center.isRunning(session))throw new IOException("任务仍在处理。");
                List<LocalAgentQueue.Item> remaining=queue.list(session);
                while(!remaining.isEmpty()) {
                    queue.remove(remaining.get(0));
                    remaining=queue.list(session);
                }
                center.discard(session); removed=true;
            }catch(IOException error){ /* Keep the conversation if task cleanup could not complete. */ }
            final boolean result=removed;
            activity.syncHandler.post(() -> {refresh();finished.accept(result);});
        });
    }
    private boolean valid(DialogUi.Sheet sheet,String session,Object owner){return sheet.dialog.isShowing()&&owner==host.chatIdentity()&&session.equals(host.sessionId());}
    private void showError(DialogUi.Sheet sheet,String session,Object owner,Exception error){activity.syncHandler.post(() -> {if(valid(sheet,session,owner)){sheet.setBusy(false,null);sheet.setError(failure(error));}});}
    private static String failure(Exception error){String text=error.getMessage();return text==null||text.isEmpty()?"队列操作未完成，请刷新后重试。":text;}
    private static String preview(String text){String line=text.replace('\n',' ').trim();return line.length()>56?line.substring(0,56)+"…":line;}
    private DialogUi.Sheet sheet(String title,String description){DialogUi.Sheet result=activity.popupUi.create("手机 Agent",title,description);sheets.add(result);result.dialog.setOnDismissListener(d->sheets.remove(result));return result;}
}
