package local.ai.anywhere;

import static local.ai.anywhere.WechatMessageAccessibilityService.*;

/** Synthetic visible trees only; this never opens WeChat or sends a real message. */
public final class WechatMessageAccessibilityServiceTest {
    private static int checks;
    private static final String WHO = "测试联系人甲", BODY = "测试正文，保持完整\n第二行。";
    public static void main(String[] args) {
        validation(); happy(); contacts(); composer(); transitions(); results();
        System.out.println("WechatMessageAccessibilityServiceTest: " + checks + " checks passed (synthetic trees; no real message)");
    }
    private static void check(boolean pass, String why) { checks++; if (!pass) throw new AssertionError(why); }
    private static void validation() {
        validate(WHO, BODY);
        for (String name : new String[]{"", " 张三", "张三 ", "张\t三", "张\u200b三", "张…三", "张...三", repeat('名', 81)}) {
            boolean denied = false; try { validate(name, BODY); } catch (IllegalArgumentException expected) { denied = true; }
            check(denied, "invalid complete recipient blocked before launch");
        }
        for (String text : new String[]{"", "  \n", "x\u0000y", repeat('字', 2001)}) {
            boolean denied = false; try { validate(WHO, text); } catch (IllegalArgumentException expected) { denied = true; }
            check(denied, "invalid complete body blocked before launch");
        }
        validate(WHO, "前后空格保留 \n"); check(true, "valid body is not trimmed or rewritten");
    }
    private static void happy() {
        Machine m = readyToChat(search(WHO, WHO));
        Decision edit = m.next(chat(WHO, "", 0, 0), 1200);
        check(edit.action == Action.SET_TEXT && BODY.equals(edit.text), "one exact full message write");
        Decision send = m.next(chat(WHO, BODY, 0, 0), 1400);
        check(send.action == Action.SEND && !m.attempted, "send decision requires real adapter dispatch before claiming attempt");
        m.attempted = true;
        Decision done = m.next(chat(WHO, "", 1, 0), 1600);
        check(done.result.status == Status.SENT_IN_UI && done.result.confirmed && done.result.sendAttempted, "new right bubble plus cleared editor after actual click");
        check(done.result.text.contains("不代表对方已收到或已读") && !done.result.text.contains(BODY) && !done.result.text.contains(WHO), "receipt does not promise delivery or repeat private content");
        check(m.next(chat(WHO, BODY, 1, 0), 1800).action == Action.WAIT, "terminal cannot send again");
        Node root = home().root;
        root.add(text("微信", 20, 500, 200, 560)); root.add(button("搜索", 100, 600, 200, 670));
        check(new Machine(WHO, BODY, 0).next(frame(root), 0).action == Action.CLICK, "unrelated duplicate labels outside navigation/toolbar do not block real home controls");
        Machine flat = readyToChat(search(WHO, WHO));
        check(flat.next(flattenChat(chat(WHO, "", 0, 0)), 1200).action == Action.SET_TEXT, "real Android flattened toolbar still checks exact middle title");
        check(flat.next(flattenChat(chat(WHO, BODY, 0, 0)), 1400).action == Action.SEND, "flat composer still requires true Button next to editor"); flat.attempted = true;
        check(flat.next(flattenChat(chat(WHO, "", 1, 0)), 1600).result.status == Status.SENT_IN_UI, "flat first outgoing message below header confirmed");
    }
    private static void contacts() {
        for (String[] names : new String[][]{{WHO, WHO}, {"测试联系人…"}, {"别的联系人"}}) {
            Machine m = afterQuery(); Frame f = search(WHO, names); Decision first = m.next(f, 200);
            Decision last = first.result != null ? first : m.next(f, 1100);
            check(last.result != null && last.result.status == Status.NOT_SENT, "ambiguous truncated or missing name never selected");
        }
        for (String label : new String[]{"查看更多联系人", "更多联系人", "查看全部联系人", "更多"}) {
            Machine m = afterQuery(); Frame f = search(WHO, WHO); f.root.children.get(1).add(button(label, 40, 600, 500, 670));
            check(m.next(f, 200).result.status == Status.NOT_SENT, "more contacts is ambiguous: " + label);
        }
        Machine m = afterQuery(); Frame f = search(WHO, WHO); f.root.children.get(1).forward = true;
        check(m.next(f, 200).result.status == Status.NOT_SENT, "scrollable unfinished contact section cannot prove unique");
        for (boolean disabled : new boolean[]{true, false}) {
            Machine blocked = afterQuery(); Frame rows = search(WHO, WHO, WHO);
            Node unavailable = rows.root.children.get(1).children.get(2);
            if (disabled) unavailable.enabled = false; else unavailable.clickable = false;
            check(blocked.next(rows, 200).result.status == Status.NOT_SENT, "visible unavailable same-name row remains ambiguous");
            blocked = afterQuery(); rows = search(WHO, WHO); unavailable = rows.root.children.get(1).children.get(1);
            if (disabled) unavailable.enabled = false; else unavailable.clickable = false;
            check(blocked.next(rows, 200).result.status == Status.NOT_SENT, "single unavailable exact primary name cannot be selected");
        }
        m = afterQuery(); f = search(WHO, WHO); Node list = f.root.children.get(1); list.forward = true;
        list.add(text("群聊", 40, 650, 400, 710)); list.add(button(WHO, 40, 730, 500, 820));
        check(m.next(f, 200).action == Action.WAIT && m.next(f, 1100).action == Action.CLICK, "complete Contacts section ends before same-name group while list continues");
        m = afterQuery(); f = search(WHO, "别名甲");
        Node other = f.root.children.get(1).children.get(1);
        other.add(text(WHO, 60, 400, 400, 430));
        check(m.next(f, 200).action == Action.WAIT && m.next(f, 1100).result.status == Status.NOT_SENT, "matched subtitle cannot stand in for primary contact title");
        m = afterQuery(); f = search(WHO, WHO); list = f.root.children.get(1);
        Node row = list.children.remove(1), wrapper = container(20, 330, 1000, 500); wrapper.add(row); list.add(wrapper);
        check(m.next(f, 200).action == Action.WAIT && m.next(f, 1100).action == Action.CLICK, "wrapped row remains selectable within Contacts");
        m = afterQuery(); f = search(WHO, WHO); list = f.root.children.get(1);
        Node header = list.children.remove(0), headerWrap = container(20, 220, 1000, 320); headerWrap.add(header); list.children.add(0, headerWrap); headerWrap.parent = list;
        check(m.next(f, 200).action == Action.WAIT && m.next(f, 1100).action == Action.CLICK, "header wrapper and result are adjacent list children");
        m = afterQuery(); f = search(WHO, WHO); f.root.children.get(1).children.get(1).bottom = 2200;
        check(m.next(f, 200).result.status == Status.NOT_SENT, "partially clipped contact cannot establish complete result");
        m = afterQuery(); f = search(WHO, WHO); f.complete = false;
        check(m.next(f, 200).result.status == Status.NOT_SENT, "bounded incomplete tree cannot prove unique");
    }
    private static void composer() {
        Machine m = readyToChat(search(WHO, WHO));
        check(m.next(chat("同名但不一致", "", 0, 0), 1200).result.status == Status.NOT_SENT, "toolbar mismatch stops before input");
        m = readyToChat(search(WHO, WHO));
        check(m.next(chat(WHO, "已有草稿", 0, 0), 1200).result.status == Status.NOT_SENT, "existing draft not overwritten");
        m = readyToChat(search(WHO, WHO));
        check(m.next(chat(WHO, BODY, 0, 0), 1200).result.status == Status.NOT_SENT, "even identical preexisting draft is not silently sent");
        m = composed();
        check(m.next(chat(WHO, BODY.substring(0, 5), 0, 0), 1400).result.status == Status.NOT_SENT, "partial body readback not sent");
        m = composed(); Frame f = chat(WHO, BODY, 0, 0); f.root.children.get(1).children.remove(1);
        f.root.add(button("发送", 700, 1300, 1040, 1380));
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "lower chat button is not a composer Send button");
        m = composed(); f = chat(WHO, BODY, 0, 0); Node send = f.root.children.get(1).children.get(1); send.className = "android.widget.TextView";
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "clickable text alone cannot substitute for real send Button");
        m = composed(); f = flattenChat(chat(WHO, BODY, 0, 0)); f.root.children.get(4).top -= 500; f.root.children.get(4).bottom -= 500;
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "flat old message button above composer not Send");
        m = composed(); f = chat(WHO, BODY, 0, 0); f.root.children.get(1).add(button("发送", 940, 1740, 1060, 1810));
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "two composer send targets are rejected");
        m = readyToChat(search(WHO, WHO)); f = voiceChat();
        check(m.next(f, 1200).action == Action.CLICK, "verified chat voice composer permits one keyboard toggle");
        check(m.next(f, 1300).action == Action.WAIT, "voice toggle not repeated on stale frame");
        check(m.next(chat(WHO, "", 0, 0), 1400).action == Action.SET_TEXT, "compose only after keyboard input becomes visible");
    }
    private static void transitions() {
        Machine m = new Machine(WHO, BODY, 0);
        check(m.next(chat("原聊天", "保留旧草稿", 0, 0), 0).action == Action.BACK, "restored ordinary chat returns home before any search");
        check(m.next(chat("原聊天", "保留旧草稿", 0, 0), 100).action == Action.WAIT, "old chat frame cannot cause a second Back");
        check(m.next(home(), 300).action == Action.CLICK, "restored chat still goes through contact search");
        m = new Machine(WHO, BODY, 0); Node details = container(0, 0, 1080, 1920);
        Node toolbar = container(0, 0, 1080, 150); toolbar.add(button("返回按钮", 10, 40, 120, 120)); toolbar.add(text("聊天信息", 350, 40, 700, 120)); details.add(toolbar);
        check(m.next(frame(details), 0).action == Action.BACK, "known details may return once");
        check(m.next(frame(details), 100).action == Action.WAIT, "details same frame not clicked repeatedly");
        check(m.next(chat("原聊天", "", 0, 0), 300).action == Action.BACK, "known details-to-chat allows second and final Back");
        check(m.next(chat("原聊天", "", 0, 0), 500).action == Action.WAIT, "at most two verified Back actions");
        m = new Machine(WHO, BODY, 0);
        check(m.next(frame(container(0, 0, 1080, 1920)), 100).action == Action.WAIT, "transient splash waits without actions");
        check(m.next(home(), 1000).action == Action.CLICK, "home after splash accepted");
        check(m.next(new Frame("other.app", null), 1200).result.status == Status.NOT_SENT, "wrong foreground package stops");
        m = afterQuery();
        check(m.next(search(WHO, WHO), TIMEOUT_MS).result.status == Status.NOT_SENT, "hard timeout independent of page events");
        m = composed(); Result cancel = m.stopped("cancel", true);
        check(cancel.status == Status.CANCELLED && !cancel.sendAttempted, "cancel before send is definitely unsent");
        m = composed(); m.next(chat(WHO, BODY, 0, 0), 1400);
        check(m.stopped("stale before dispatch", true).status == Status.CANCELLED, "planned send is not a claimed attempt before adapter dispatch");
    }
    private static void results() {
        for (boolean outgoing : new boolean[]{false, true}) {
            Machine m = composed();
            Frame before = chat(WHO, BODY, outgoing ? 1 : 0, outgoing ? 0 : 1);
            check(m.next(before, 1400).action == Action.SEND, "send after exact old message count captured"); m.attempted = true;
            Frame same = chat(WHO, "", outgoing ? 1 : 0, outgoing ? 0 : 1);
            check(m.next(same, 1600).result == null, "old same-text message never proves new send");
            Result timeout = m.next(same, TIMEOUT_MS).result;
            check(timeout.status == Status.SEND_UNCONFIRMED && timeout.sendAttempted && !timeout.confirmed, "after click unknown result must not resend");
        }
        Machine m = composed(); m.next(chat(WHO, BODY, 0, 0), 1400); m.attempted = true;
        check(m.next(chat(WHO, "", 0, 1), 1600).result == null, "new incoming same text is not outgoing confirmation");
        check(m.next(chat(WHO, BODY, 1, 0), 1800).result == null, "bubble without clearing input is not confirmed");
        check(m.stopped("user switched", true).status == Status.SEND_UNCONFIRMED, "cancel after send remains honest unknown");
        m = composed(); m.next(chat(WHO, BODY, 0, 0), 1400);
        check(m.next(chat(WHO, "", 1, 0), 1600).result == null, "no actual dispatch cannot be confirmed by coincidental UI changes");
        m = composed(); m.next(chat(WHO, BODY, 0, 0), 1400); m.attempted = true;
        Frame topBubble = chat(WHO, "", 1, 0);
        check(topBubble.root.children.get(2).top < 1920 / 3, "fixture first bubble is within upper third below toolbar");
        check(m.next(topBubble, 1600).result.status == Status.SENT_IN_UI, "first bubble below header works even in upper third");
    }
    private static Machine afterQuery() {
        Machine m = new Machine(WHO, BODY, 0);
        check(m.next(home(), 0).action == Action.CLICK, "home search exactly once");
        Decision query = m.next(search("", WHO), 100);
        check(query.action == Action.SET_TEXT && WHO.equals(query.text), "full exact name query once");
        return m;
    }
    private static Machine readyToChat(Frame result) {
        Machine m = afterQuery(); check(m.next(result, 200).action == Action.WAIT, "results must settle");
        check(m.next(result, 1100).action == Action.CLICK, "unique contact row selected after settle"); return m;
    }
    private static Machine composed() { Machine m = readyToChat(search(WHO, WHO)); check(m.next(chat(WHO, "", 0, 0), 1200).action == Action.SET_TEXT, "compose only verified chat"); return m; }
    private static Frame home() {
        Node root = container(0, 0, 1080, 1920); root.add(button("搜索按钮", 900, 40, 1030, 130));
        int x = 0; for (String label : new String[]{"微信", "通讯录", "发现", "我"}) { root.add(button(label, x, 1800, x + 250, 1900)); x += 270; }
        return frame(root);
    }
    private static Frame search(String query, String... names) {
        Node root = container(0, 0, 1080, 1920); Node input = text(query, 80, 30, 850, 140); input.editable = true; input.description = "搜索联系人"; root.add(input);
        Node list = container(0, 180, 1080, 1650); list.className = "android.widget.ListView"; list.add(text("联系人", 40, 230, 400, 300));
        int y = 340; for (String name : names) { list.add(button(name, 40, y, 1000, y + 110)); y += 140; }
        root.add(list); return frame(root);
    }
    private static Frame chat(String title, String draft, int outgoing, int incoming) {
        Node root = container(0, 0, 1080, 1920), bar = container(0, 0, 1080, 160);
        bar.add(button("返回按钮", 10, 40, 130, 130)); bar.add(text(title, 200, 40, 830, 130)); bar.add(button("聊天信息", 900, 40, 1060, 130)); root.add(bar);
        Node composer = container(0, 1700, 1080, 1840), input = text(draft, 100, 1720, 850, 1820); input.editable = true; input.className = "com.tencent.mm.ui.widget.cedit.api.MMFlexEditText";
        composer.add(input); composer.add(button("发送", 870, 1720, 1060, 1820)); root.add(composer);
        int y = 230; for (int i = 0; i < outgoing; i++) { root.add(text(BODY, 450, y, 1040, y + 100)); y += 120; }
        for (int i = 0; i < incoming; i++) { root.add(text(BODY, 40, y, 630, y + 100)); y += 120; }
        return frame(root);
    }
    private static Frame voiceChat() {
        Frame result = chat(WHO, "", 0, 0); Node composer = result.root.children.get(1); composer.children.clear();
        composer.add(button("按住 说话", 120, 1720, 850, 1820)); composer.add(button("语音说话与键盘输入切换", 10, 1720, 100, 1820)); return result;
    }
    private static Frame frame(Node root) { return new Frame(PACKAGE, root); }
    private static Frame flattenChat(Frame input) {
        Node flat = container(0, 0, 1080, 1920);
        for (Node child : input.root.children) {
            if (!child.children.isEmpty()) for (Node part : new java.util.ArrayList<Node>(child.children)) flat.add(part);
            else flat.add(child);
        }
        return frame(flat);
    }
    private static Node container(int l, int t, int r, int b) { Node n = new Node(); n.left=l; n.top=t; n.right=r; n.bottom=b; return n; }
    private static Node text(String text, int l, int t, int r, int b) { Node n = container(l,t,r,b); n.text=text; n.className="android.widget.TextView"; return n; }
    private static Node button(String text, int l, int t, int r, int b) { Node n = text(text,l,t,r,b); n.className="android.widget.Button"; n.clickable=true; return n; }
    private static String repeat(char c, int count) { char[] value = new char[count]; java.util.Arrays.fill(value,c); return new String(value); }
}
