package local.ai.anywhere;

import java.time.ZonedDateTime;

public final class NativeCheckinsTest {
    private static int checks;
    public static void main(String[] args) {
        for(String pkg:new String[]{"com.taobao.taobao","com.jingdong.app.mall","com.eg.android.AlipayGphone"}) require(NativeCheckins.known(pkg),"fixed configured app");
        for(String pkg:new String[]{null,"","com.tencent.mm","com.taobao.taobao.fake","com.android.settings"})require(!NativeCheckins.known(pkg),"not an arbitrary-app service");
        for(String text:new String[]{"签到","立即签到","每日签到"})require(NativeCheckinAccessibilityService.action(text),"exact visible check-in action");
        for(String text:new String[]{"领取优惠券","签到领券","去下单","支付","授权登录","立即签到领取礼包","<签到>","签到推荐","sign in"})require(!NativeCheckinAccessibilityService.action(text),"no promotional/login/fuzzy action");
        for(String text:new String[]{"已签到","今日已签到","今天已签到","签到成功"})require(NativeCheckinAccessibilityService.confirmed(text),"explicit UI receipt");
        for(String text:new String[]{"已连续签到3天","签到成功可领券","点击签到","明天签到","成功"})require(!NativeCheckinAccessibilityService.confirmed(text),"no invented success from adjacent promotional copy");
        for(String text:new String[]{"请输入验证码","确认支付","请输入支付密码","人脸验证","授权登录","Enter Password","Pay Now"})require(NativeCheckinAccessibilityService.blocked(text),"sensitive flow stops");
        for(String text:new String[]{"首页","我的淘宝","收付款","日历","已签到"})require(!NativeCheckinAccessibilityService.blocked(text),"ordinary page label not itself a forbidden operation");
        long before=ZonedDateTime.parse("2026-12-09T07:59:00+08:00[Asia/Shanghai]").toInstant().toEpochMilli();
        long at=ZonedDateTime.parse("2026-12-09T08:00:00+08:00[Asia/Shanghai]").toInstant().toEpochMilli();
        require(NativeCheckins.nextAt(before,480,"Asia/Shanghai")==at,"before 8 schedules today 8");
        require(NativeCheckins.nextAt(at,480,"Asia/Shanghai")==at+86400000L,"due alarm re-arms tomorrow, no zero-delay loop");
        long dst=ZonedDateTime.parse("2026-03-28T09:00:00+01:00[Europe/Berlin]").toInstant().toEpochMilli();
        long next=NativeCheckins.nextAt(dst,480,"Europe/Berlin");
        require(java.time.Instant.ofEpochMilli(next).atZone(java.time.ZoneId.of("Europe/Berlin")).getHour()==8,"local 8 survives DST instead of fixed 24h");
        boolean rejected=false;try{NativeCheckins.nextAt(at,1440,"Asia/Shanghai");}catch(IllegalArgumentException expected){rejected=true;}require(rejected,"invalid schedule cannot arm");
        System.out.println("NativeCheckinsTest: "+checks+" checks passed; no app or account accessed");
    }
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
}
