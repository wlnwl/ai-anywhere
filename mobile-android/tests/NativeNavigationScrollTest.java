package local.ai.anywhere;

public final class NativeNavigationScrollTest {
    private static int checks;
    public static void main(String[] args) {
        NativeAppNavigationService.ScrollSearch search = new NativeAppNavigationService.ScrollSearch();
        eq(search.next("first", 1, false, 0), 0, "first observation does not scroll");
        eq(search.next("first", 1, false, 180), 1, "stable unique ordinary list can scroll");
        search.scrolled("first", 180);
        eq(search.next("moving", 1, false, 360), 0, "animation does not trigger another scroll");
        eq(search.next("first", 1, false, 900), 0, "unchanged page waits briefly");
        eq(search.next("second", 1, false, 1080), 0, "new page must stabilize");
        eq(search.next("second", 1, false, 1260), 1, "second stable page can scroll once");
        search.scrolled("second", 1260);
        eq(search.next("third", 1, false, 2000), 0, "third page first observation");
        eq(search.next("third", 1, false, 2180), 2, "three pages total; no fourth-page scroll");
        for (int lists : new int[]{0,2,3}) {
            search = new NativeAppNavigationService.ScrollSearch(); search.next("menu", lists, false, 0);
            eq(search.next("menu", lists, false, 180), 2, "absent or ambiguous lists do not scroll");
        }
        search = new NativeAppNavigationService.ScrollSearch(); search.next("editable", 1, true, 0);
        eq(search.next("editable", 1, true, 180), 2, "editable page is never scrolled");
        search = new NativeAppNavigationService.ScrollSearch(); search.next("same", 1, false, 0); search.next("same", 1, false, 180); search.scrolled("same",180);
        eq(search.next("same",1,false,1780),2,"unchanged scroll stops, never retries");
        search = new NativeAppNavigationService.ScrollSearch();
        eq(search.next("a",1,false,0),0,"new attempt has fresh budget");
        eq(search.next("b",1,false,180),0,"changing page not stable");
        eq(search.next("c",1,false,360),0,"continuous changes never scroll");
        check(NativeAppNavigation.parse("/应用 在 设置 点 Display")[1].equals("Display"), "actual QA human command");
        check(!NativeAppNavigation.matches("/应用 在 支付宝 点 确认付款"), "transaction label stays unsupported");
        System.out.println("NativeNavigationScrollTest: " + checks + " checks passed");
    }
    private static void eq(int value,int expected,String label){check(value==expected,label);}
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
}
