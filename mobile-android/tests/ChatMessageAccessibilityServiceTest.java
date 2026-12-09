package local.ai.anywhere;

import static local.ai.anywhere.WechatMessageAccessibilityService.*;

/** Shared runtime decisions only: synthetic QQ and an independently named messaging app. */
public final class ChatMessageAccessibilityServiceTest {
    private static int checks;
    private static final String WHO = "测试好友甲", BODY = "我六点到\n请保留完整正文。";
    private static final String QQ = "com.tencent.mobileqq", GENERIC = "local.ai.anywhere.syntheticmessenger";
    public static void main(String[] args) {
        for (String pkg : new String[]{QQ, GENERIC}) {
            happy(pkg); scopes(pkg); contactBoundaries(pkg); composeBoundaries(pkg); resultBoundaries(pkg);
        }
        newChatPicker(); asciiSemanticLabels(); searchHintsAndSecrets();
        for (String bad : new String[]{null, "", "QQ", "com.tencent.mobileqq/other", "local.ai.anywhere", "local.ai.anywhere\n"}) {
            boolean rejected = false;
            try { new Machine(bad, WHO, BODY, 0); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "invalid target package rejected before any launch");
        }
        check(new Machine(WHO, BODY, 0).mode == Mode.WECHAT, "legacy constructor retains exact WeChat semantics");
        check(new Machine(QQ, WHO, BODY, 0).mode == Mode.QQ, "QQ has explicit known semantics");
        check(new Machine(GENERIC, WHO, BODY, 0).mode == Mode.GENERIC, "another exact app uses bounded generic semantics");
        System.out.println("ChatMessageAccessibilityServiceTest: " + checks + " checks passed (synthetic trees; no real messages)");
    }
    private static void check(boolean value, String why) { checks++; if (!value) throw new AssertionError(why); }
    private static void happy(String pkg) {
        Machine m = selected(pkg);
        Decision edit = m.next(chat(pkg, WHO, "", 0, false), 1200);
        check(edit.action == Action.SET_TEXT && BODY.equals(edit.text), "one exact message write after verified title");
        check(m.next(chat(pkg, WHO, BODY, 0, false), 1400).action == Action.SEND && !m.attempted, "one planned send, no invented click");
        m.attempted = true;
        Result done = m.next(chat(pkg, WHO, "", 1, false), 1600).result;
        check(done != null && done.status == Status.SENT_IN_UI && done.confirmed && done.sendAttempted, "new outgoing bubble and cleared editor confirm only interface outcome");
        check(done.text.contains("不代表对方已收到或已读") && !done.text.contains(WHO) && !done.text.contains(BODY), "receipt is honest and contains no private body");
        check(m.next(chat(pkg, WHO, BODY, 1, false), 1800).action == Action.WAIT, "terminal cannot send twice");
        m = selected(pkg);
        check(m.next(flat(chat(pkg, WHO, "", 0, false)), 1200).action == Action.SET_TEXT, "flat title has same strict toolbar geometry");
        check(m.next(flat(chat(pkg, WHO, BODY, 0, false)), 1400).action == Action.SEND, "flat composer has real same-row Button");
    }
    private static void scopes(String pkg) {
        Machine m = machine(pkg);
        check(m.next(new Frame("local.ai.anywhere", null), 0).action == Action.WAIT, "initial own app transition waits");
        check(m.next(frame(pkg, box(0, 0, 1080, 1920)), 500).action == Action.WAIT, "blank splash produces no action");
        check(m.next(home(pkg), 1000).action == Action.CLICK, "recognized home after splash");
        check(m.next(home(pkg), 1200).action == Action.WAIT, "old home frame does not repeat search click");
        check(m.next(new Frame(PACKAGE, home(pkg).root), 1400).result.status == Status.NOT_SENT, "a different messaging app is not allowed");
        m = machine(pkg);
        check(m.next(chat(pkg, WHO, "old draft", 0, false), 0).action == Action.BACK, "restored chat never skips fresh contact search");
        check(m.next(chat(pkg, WHO, "old draft", 0, false), 200).action == Action.WAIT, "back is not repeated on stale tree");
        check(m.next(home(pkg), 400).action == Action.CLICK, "restored chat returns through exact search");
        m = machine(pkg); Frame onlySearch = home(pkg); onlySearch.root.children.remove(2);
        check(m.next(onlySearch, 3600).result.status == Status.NOT_SENT, "generic search without contacts navigation is unsupported");
        m = afterQuery(pkg);
        check(m.next(results(pkg, header(pkg), WHO), TIMEOUT_MS).result.status == Status.NOT_SENT, "deadline ends all unfinished screens");
        m = selected(pkg);
        check(m.stopped("user cancelled", true).status == Status.CANCELLED, "cancel before editing is unsent");
        check(m.next(chat(pkg, WHO, BODY, 0, false), 1600).action == Action.WAIT, "cancelled request never resumes");
    }
    private static void contactBoundaries(String pkg) {
        for (String label : new String[]{"群聊", "频道", "群成员", "群聊成员", "最近搜索", "搜索历史", "历史搜索", "Groups", "Group members", "Recent searches"}) {
            Machine m = afterQuery(pkg); Frame f = results(pkg, label, WHO);
            Decision first = m.next(f, 200), last = first.result != null ? first : m.next(f, 1100);
            check(last.result != null && last.result.status == Status.NOT_SENT, "non-contact section cannot supply recipient: " + label);
        }
        for (String label : new String[]{"查看更多", "更多好友", "查看更多联系人", "See all", "More contacts"}) {
            Machine m = afterQuery(pkg); Frame f = results(pkg, header(pkg), WHO);
            f.root.children.get(1).add(button(label, 40, 650, 1000, 740));
            check(m.next(f, 200).result.status == Status.NOT_SENT, "partial results never imply unique contact");
        }
        for (boolean disabled : new boolean[]{true, false}) {
            Machine m = afterQuery(pkg); Frame f = results(pkg, header(pkg), WHO, WHO);
            Node duplicate = f.root.children.get(1).children.get(2);
            if (disabled) duplicate.enabled = false; else duplicate.clickable = false;
            check(m.next(f, 200).result.status == Status.NOT_SENT, "unavailable duplicate primary name is still ambiguous");
        }
        Machine m = afterQuery(pkg); Frame f = results(pkg, header(pkg), "另一个名字");
        f.root.children.get(1).children.get(1).add(text(WHO, 50, 410, 500, 450));
        m.next(f, 200); check(m.next(f, 1100).result.status == Status.NOT_SENT, "matching subtitle is not a contact name");
        m = afterQuery(pkg); f = results(pkg, header(pkg), WHO);
        Node list = f.root.children.get(1); list.forward = true;
        check(m.next(f, 200).result.status == Status.NOT_SENT, "additional unseen rows may duplicate the name");
        m = afterQuery(pkg); f = results(pkg, header(pkg), WHO); f.complete = false;
        check(m.next(f, 200).result.status == Status.NOT_SENT, "incomplete bounded tree blocks selection");
        m = afterQuery(pkg); f = results(pkg, header(pkg), WHO); list = f.root.children.get(1);
        list.add(text("群聊", 40, 650, 500, 720)); list.add(button(WHO, 40, 740, 1000, 850));
        m.next(f, 200); check(m.next(f, 1100).action == Action.CLICK, "group same-name row after complete contacts boundary is never selected");
        m = afterQuery(pkg); f = results(pkg, header(pkg), WHO); f.root.add(text("群成员", 300, 0, 600, 28));
        check(m.next(f, 200).result.status == Status.NOT_SENT, "contacts word in a group-member screen is not a friend search");
        m = afterQuery(pkg); f = results(pkg, header(pkg), WHO); list = f.root.children.get(1);
        list.add(button("同名…", 40, 600, 1000, 700));
        check(m.next(f, 200).result.status == Status.NOT_SENT, "truncated other name may be exact same target");
    }
    private static void composeBoundaries(String pkg) {
        Machine m = selected(pkg);
        check(m.next(chat(pkg, "错误收件人", "", 0, false), 1200).result.status == Status.NOT_SENT, "wrong toolbar title is blocked");
        for (String draft : new String[]{"existing draft", BODY}) {
            m = selected(pkg); check(m.next(chat(pkg, WHO, draft, 0, false), 1200).result.status == Status.NOT_SENT, "preexisting draft never overwritten or sent");
        }
        m = composed(pkg); Frame f = chat(pkg, WHO, BODY, 0, false);
        f.root.children.get(1).children.get(1).className = "android.widget.ImageButton";
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "picture/icon button cannot substitute for exact Send Button");
        m = composed(pkg); f = chat(pkg, WHO, BODY, 0, false); f.root.children.get(1).children.remove(1);
        f.root.add(button("发送", 870, 1200, 1060, 1300));
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "old message action outside input row is not Send");
        m = composed(pkg);
        check(m.next(chat(pkg, WHO, BODY.substring(0, 2), 0, false), 1400).result.status == Status.NOT_SENT, "partial text is not sent");
        m = composed(pkg); f = chat(pkg, WHO, BODY, 0, false); f.root.children.get(1).add(button("Send", 900, 1720, 1050, 1820));
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "ambiguous send action is rejected");
    }
    private static void resultBoundaries(String pkg) {
        Machine m = composed(pkg);
        m.next(chat(pkg, WHO, BODY, 1, false), 1400); m.attempted = true;
        check(m.next(chat(pkg, WHO, "", 1, false), 1600).result == null, "old outgoing equal text is not a new result");
        check(m.next(chat(pkg, WHO, "", 2, true), 1800).result == null, "incoming equal text is not outgoing confirmation");
        Result timeout = m.next(chat(pkg, WHO, "", 1, false), TIMEOUT_MS).result;
        check(timeout.status == Status.SEND_UNCONFIRMED && timeout.sendAttempted && !timeout.confirmed, "attempt without visible evidence remains unknown, never resent");
        check(m.next(chat(pkg, WHO, BODY, 1, false), TIMEOUT_MS + 1).action == Action.WAIT, "unknown result cannot cause retry");
        m = composed(pkg); m.next(chat(pkg, WHO, BODY, 0, false), 1400); m.attempted = true;
        check(m.stopped("app changed", true).status == Status.SEND_UNCONFIRMED, "late cancellation reports uncertain outcome");
    }
    private static void newChatPicker() {
        Machine m = machine(GENERIC); Frame h = newChatHome();
        check(m.next(h, 0).action == Action.CLICK && m.phase == Phase.NEW_CONTACTS, "explicit new message from communication home opens bounded contact picker");
        check(m.next(h, 100).action == Action.WAIT, "new message button is not repeated");
        Frame pick = picker("", WHO);
        check(m.next(pick, 200).action == Action.SET_TEXT, "search only after explicit Select a contact page");
        pick = picker(WHO, WHO);
        check(m.next(pick, 300).action == Action.WAIT, "picker results settle");
        check(m.next(pick, 1200).action == Action.CLICK, "unique complete main name in explicit person picker");
        check(m.next(chat(GENERIC, WHO, "", 0, false), 1400).action == Action.SET_TEXT, "picker still requires exact chat title and empty editor");
        m = afterQuery(GENERIC); pick = picker(WHO, WHO);
        m.next(pick, 200); check(m.next(pick, 1100).result.status == Status.NOT_SENT, "direct global search cannot infer person section from an unrelated page title");
        m = machine(GENERIC); Frame unknown = newChatHome(); unknown.root.children.get(0).text = "News";
        check(m.next(unknown, 3600).result.status == Status.NOT_SENT, "new message label alone is not an accepted starting page");
        m = machine(GENERIC); m.next(h, 0); pick = picker("", WHO); pick.root.children.get(0).children.get(1).text = "Chats";
        check(m.next(pick, 200).action == Action.WAIT, "mixed chats search without singular picker context is not edited");
        m = machine(GENERIC); m.next(h, 0); m.next(picker("", WHO), 200); pick = picker(WHO, WHO);
        pick.root.children.get(2).children.get(0).checkable = true;
        check(m.next(pick, 300).result.status == Status.NOT_SENT, "multi-select contact checkbox cannot be selected as direct chat");
        m = machine(GENERIC); m.next(h, 0); m.next(picker("", WHO), 200); pick = picker(WHO, WHO);
        pick.root.children.get(2).add(button("More contacts", 40, 600, 1000, 680));
        check(m.next(pick, 300).result.status == Status.NOT_SENT, "person picker also rejects incomplete result pages");
    }
    private static void asciiSemanticLabels() {
        Machine m = machine(GENERIC);
        check(m.next(allCaps(home(GENERIC)), 0).action == Action.CLICK, "SEARCH and navigation ALL CAPS are semantic labels");
        Frame f = allCaps(results(GENERIC, "People", WHO)); f.root.children.get(0).text = "";
        check(m.next(f, 100).action == Action.SET_TEXT, "SEARCH CONTACTS description remains a search field");
        f = allCaps(results(GENERIC, "People", WHO)); m.next(f, 200);
        check(m.next(f, 1100).action == Action.CLICK, "PEOPLE result heading accepted");
        check(m.next(allCaps(chat(GENERIC, WHO, "", 0, false)), 1200).action == Action.SET_TEXT, "BACK and CHAT INFO accepted with exact title");
        f = allCaps(chat(GENERIC, WHO, BODY, 0, false));
        f.root.add(text("SEND", 870, 1100, 1060, 1200));
        check(m.next(f, 1400).action == Action.SEND, "Android Button SEND is accepted; message-text SEND is ignored");
        m.attempted = true;
        check(m.next(allCaps(chat(GENERIC, WHO, "", 1, false)), 1600).result.status == Status.SENT_IN_UI, "uppercase semantics retain normal one-send receipt");
        m = afterQuery(GENERIC); f = allCaps(results(GENERIC, "People", WHO));
        f.root.children.get(1).add(button("MORE CONTACTS", 40, 650, 1000, 740));
        check(m.next(f, 200).result.status == Status.NOT_SENT, "MORE CONTACTS uppercase still blocks incomplete results");
        m = afterQuery(GENERIC); f = results(GENERIC, "People", "Someone else");
        f.root.children.get(1).add(text("GROUPS", 40, 650, 1000, 740));
        f.root.children.get(1).add(button(WHO, 40, 750, 1000, 850)); m.next(f, 200);
        check(m.next(f, 1100).result.status == Status.NOT_SENT, "GROUPS uppercase boundary prevents matching group row");
        m = new Machine(GENERIC, "Alice", "Hello", 0); m.next(home(GENERIC), 0);
        f = results(GENERIC, "People", "alice"); f.root.children.get(0).text = ""; m.next(f, 100);
        f.root.children.get(0).text = "Alice"; m.next(f, 200);
        check(m.next(f, 1100).result.status == Status.NOT_SENT, "Alice and alice are different exact contact names");
        m = asciiSelected();
        check(m.next(chat(GENERIC, "ALICE", "", 0, false), 1200).result.status == Status.NOT_SENT, "chat title case never folds");
        m = asciiSelected(); check(m.next(chat(GENERIC, "Alice", "", 0, false), 1200).action == Action.SET_TEXT, "exact case title can compose");
        check(m.next(chat(GENERIC, "Alice", "HELLO", 0, false), 1400).result.status == Status.NOT_SENT, "body case never folds before send");
        check(!text("ſend", 0,0,10,10).says("Send"), "Unicode lookalike is not ASCII case folding");
    }
    private static void searchHintsAndSecrets() {
        for (String hint : new String[]{"Search", "SEARCH CONTACTS", "搜索", "搜索联系人"}) {
            Machine m = machine(GENERIC); m.next(home(GENERIC), 0);
            Frame f = results(GENERIC, "People", WHO); Node query = f.root.children.get(0);
            query.text = ""; query.description = ""; query.hint = hint;
            Decision d = m.next(f, 100);
            check(d.action == Action.SET_TEXT && WHO.equals(d.text), "public hint-only search identified: " + hint);
        }
        Machine m = machine(GENERIC); m.next(home(GENERIC), 0);
        Frame f = results(GENERIC, "People", WHO); Node query = f.root.children.get(0);
        query.text = ""; query.description = ""; query.hint = "Message";
        check(m.next(f, 100).action == Action.WAIT, "unrelated hint is not a search signal");
        query.hint = "Search"; query.description = "Search"; query.password = true;
        check(m.next(f, 200).action == Action.WAIT, "secret search-shaped field is never read or edited");
        m = afterQuery(GENERIC); f = results(GENERIC, "People", "");
        f.root.children.get(1).children.get(1).hint = WHO; m.next(f, 200);
        check(m.next(f, 1100).result.status == Status.NOT_SENT, "contact name cannot come from a hint");
        m = selected(GENERIC); f = chat(GENERIC, "", "", 0, false);
        f.root.children.get(0).children.get(1).hint = WHO;
        check(m.next(f, 1200).result.status == Status.NOT_SENT, "recipient toolbar cannot come from a hint");
        m = composed(GENERIC); f = chat(GENERIC, WHO, "", 0, false);
        f.root.children.get(1).children.get(0).hint = BODY;
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "message readback cannot come from a hint");
        m = afterQuery(GENERIC); f = results(GENERIC, "People", WHO);
        Node contact = f.root.children.get(1).children.get(1); contact.password = true;
        contact.description = WHO; contact.hint = WHO; contact.add(button(WHO, 60, 360, 800, 430));
        m.next(f, 200); check(m.next(f, 1100).result.status == Status.NOT_SENT, "password node and descendants cannot supply a contact");
        m = composed(GENERIC); m.next(chat(GENERIC, WHO, BODY, 0, false), 1400); m.attempted = true;
        f = chat(GENERIC, WHO, "", 1, false); f.root.children.get(2).password = true;
        check(m.next(f, 1600).result == null, "secret text cannot prove sent message");
        m = composed(GENERIC); f = chat(GENERIC, WHO, BODY, 0, false); f.root.children.get(1).children.get(1).password = true;
        check(m.next(f, 1400).result.status == Status.NOT_SENT, "secret label cannot identify Send action");
    }
    private static Machine asciiSelected() {
        Machine m = new Machine(GENERIC, "Alice", "Hello", 0); m.next(home(GENERIC), 0);
        Frame f = results(GENERIC, "People", "Alice"); f.root.children.get(0).text = ""; m.next(f, 100);
        f.root.children.get(0).text = "Alice"; m.next(f, 200);
        check(m.next(f, 1100).action == Action.CLICK, "exact-case ASCII contact selected"); return m;
    }
    private static Frame allCaps(Frame frame) { allCaps(frame.root); return frame; }
    private static void allCaps(Node node) {
        node.text = node.text.toUpperCase(java.util.Locale.ROOT);
        node.description = node.description.toUpperCase(java.util.Locale.ROOT);
        for (Node child : node.children) allCaps(child);
    }
    private static Frame newChatHome() {
        Node root = box(0, 0, 1080, 1920);
        root.add(text("Chats", 100, 40, 500, 130)); root.add(button("New message", 900, 1700, 1050, 1810));
        return frame(GENERIC, root);
    }
    private static Frame picker(String query, String... names) {
        Node root = box(0, 0, 1080, 1920), bar = box(0, 0, 1080, 160);
        bar.add(button("Back", 10, 40, 130, 130)); bar.add(text("Select a contact", 200, 40, 830, 130)); root.add(bar);
        Node input = text(query, 80, 180, 850, 280); input.editable = true; input.description = "Search contacts"; root.add(input);
        Node list = box(0, 300, 1080, 1650); list.className = "android.widget.ListView";
        int y = 340; for (String name : names) { list.add(button(name, 40, y, 1000, y + 110)); y += 140; }
        root.add(list); return frame(GENERIC, root);
    }
    private static Machine machine(String pkg) { return new Machine(pkg, WHO, BODY, 0); }
    private static Machine afterQuery(String pkg) {
        Machine m = machine(pkg);
        check(m.next(home(pkg), 0).action == Action.CLICK, "home search click");
        Frame search = results(pkg, header(pkg), WHO); search.root.children.get(0).text = "";
        Decision d = m.next(search, 100);
        check(d.action == Action.SET_TEXT && WHO.equals(d.text), "exact full contact name written"); return m;
    }
    private static Machine selected(String pkg) {
        Machine m = afterQuery(pkg); Frame f = results(pkg, header(pkg), WHO);
        check(m.next(f, 200).action == Action.WAIT, "results settle");
        check(m.next(f, 1100).action == Action.CLICK, "one unique friend selected"); return m;
    }
    private static Machine composed(String pkg) { Machine m = selected(pkg); check(m.next(chat(pkg, WHO, "", 0, false), 1200).action == Action.SET_TEXT, "verified empty input"); return m; }
    private static String header(String pkg) { return QQ.equals(pkg) ? "好友" : "People"; }
    private static Frame home(String pkg) {
        Node root = box(0, 0, 1080, 1920); root.add(button(QQ.equals(pkg) ? "搜索" : "Search", 900, 40, 1050, 130));
        root.add(button(QQ.equals(pkg) ? "消息" : "Chats", 20, 1800, 450, 1900));
        root.add(button(QQ.equals(pkg) ? "联系人" : "Contacts", 550, 1800, 1000, 1900)); return frame(pkg, root);
    }
    private static Frame results(String pkg, String header, String... names) {
        Node root = box(0, 0, 1080, 1920), input = text(WHO, 80, 30, 850, 140);
        input.editable = true; input.description = QQ.equals(pkg) ? "搜索好友" : "Search contacts"; root.add(input);
        Node list = box(0, 180, 1080, 1650); list.className = "android.widget.ListView"; list.add(text(header, 40, 230, 600, 300));
        int y = 340; for (String name : names) { list.add(button(name, 40, y, 1000, y + 110)); y += 140; }
        root.add(list); return frame(pkg, root);
    }
    private static Frame chat(String pkg, String title, String body, int bubbles, boolean incoming) {
        Node root = box(0, 0, 1080, 1920), bar = box(0, 0, 1080, 160);
        bar.add(button(QQ.equals(pkg) ? "返回按钮" : "Back", 10, 40, 130, 130));
        bar.add(text(title, 200, 40, 830, 130));
        bar.add(button(QQ.equals(pkg) ? "聊天设置" : "Chat info", 900, 40, 1060, 130)); root.add(bar);
        Node composer = box(0, 1700, 1080, 1840), editor = text(body, 100, 1720, 850, 1820);
        editor.editable = true; editor.className = "android.widget.EditText"; composer.add(editor);
        composer.add(button(QQ.equals(pkg) ? "发送" : "Send", 870, 1720, 1060, 1820)); root.add(composer);
        int y = 230;
        for (int i = 0; i < bubbles; i++) { root.add(text(BODY, incoming ? 40 : 450, y, incoming ? 630 : 1040, y + 100)); y += 120; }
        return frame(pkg, root);
    }
    private static Frame flat(Frame input) {
        Node root = box(0, 0, 1080, 1920);
        for (Node node : input.root.children) {
            if (node.children.isEmpty()) root.add(node);
            else for (Node part : new java.util.ArrayList<Node>(node.children)) root.add(part);
        }
        return frame(input.pkg, root);
    }
    private static Frame frame(String pkg, Node root) { return new Frame(pkg, root); }
    private static Node box(int l, int t, int r, int b) { Node n = new Node(); n.left=l; n.top=t; n.right=r; n.bottom=b; return n; }
    private static Node text(String value, int l, int t, int r, int b) { Node n = box(l,t,r,b); n.text=value; n.className="android.widget.TextView"; return n; }
    private static Node button(String value, int l, int t, int r, int b) { Node n = text(value,l,t,r,b); n.clickable=true; n.className="android.widget.Button"; return n; }
}
