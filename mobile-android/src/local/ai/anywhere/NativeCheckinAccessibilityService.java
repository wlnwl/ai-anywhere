package local.ai.anywhere;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Fixed, visible check-in workflow only. No credentials, screenshots, gestures or model commands. */
public final class NativeCheckinAccessibilityService extends AccessibilityService {
    private static NativeCheckinAccessibilityService live;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable poll=this::inspect;
    private String target;
    private boolean entered,clicked,claimed;
    private long deadline;
    @Override protected void onServiceConnected(){super.onServiceConnected();live=this;checkVisible();}
    static void checkVisible(){if(live!=null)live.tryVisible();}
    static void cancel(){if(live!=null)live.finish("用户已关闭例程，当前签到检查结束。",false);}
    static String startFromUi(MainActivity activity,String pkg){
        if(!activity.foreground||!NativeCheckins.known(pkg))return "请从当前页面选择已配置的应用。";
        if(!NativeCheckins.due(activity,pkg))return "该应用的例程未启用，或尚未到你保存的每日时间。请先核对设置。";
        if(NativeCheckins.attempted(activity,pkg))return "今天已尝试过一次签到交互。为避免重复，不会再次点击；请在应用内核对。";
        if(live==null)return "请先在系统设置开启「AI Anywhere 每日签到」，返回后再点本页继续。";
        if(live.target!=null)return "已有一个签到检查正在进行，请先核对该项回执。";
        Intent launch=activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if(launch==null)return "当前资料未安装或不能打开这个应用。";
        live.begin(pkg);
        try{activity.startActivity(launch.setPackage(pkg));return null;}
        catch(RuntimeException unavailable){live.finish("系统未能打开这个应用，未执行签到。",false);return "系统未能打开这个应用。";}
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if(event==null)return;
        if(target==null){CharSequence pkg=event.getPackageName();if(pkg!=null&&NativeCheckins.autoEligible(this,pkg.toString()))tryVisible();}
    }
    private boolean unlocked(){KeyguardManager key=getSystemService(KeyguardManager.class);android.os.PowerManager power=getSystemService(android.os.PowerManager.class);return key!=null&&power!=null&&power.isInteractive()&&!key.isDeviceLocked()&&!key.isKeyguardLocked();}
    private void tryVisible(){
        if(target!=null||!unlocked())return;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root==null)return;
        try{String pkg=root.getPackageName()==null?"":root.getPackageName().toString();if(NativeCheckins.autoEligible(this,pkg)&&!NativeCheckins.attempted(this,pkg))begin(pkg);}
        finally{root.recycle();}
    }
    private void begin(String pkg){target=pkg;entered=false;clicked=false;claimed=false;deadline=SystemClock.elapsedRealtime()+15000;main.removeCallbacks(poll);main.postDelayed(poll,450);}
    private void inspect(){
        if(target==null)return;
        if(!unlocked()||!NativeCheckins.due(this,target)){finish("手机已锁定或例程已停用，未继续签到。",false);return;}
        if(SystemClock.elapsedRealtime()>=deadline){finish(clicked||claimed?"已进行一次可见签到交互，但未读到明确的已签到状态。请在应用内核对，今天不会自动重试。":"未找到唯一可见的签到入口，未点击。请在应用内打开签到页面后从例程页重查。",false);return;}
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root!=null)try{
            String pkg=root.getPackageName()==null?"":root.getPackageName().toString();
            if(!target.equals(pkg)){
                if(entered){finish("已离开目标应用，检查停止；没有确认签到成功。",false);return;}
            }else{
                entered=true;Screen screen=new Screen();
                try{
                    collect(root,screen,0);
                    if(screen.blocked){finish("当前页面涉及登录、认证或支付，已停止，未继续点击。请亲自处理后核对。",false);return;}
                    if(screen.confirmed){finish(clicked||claimed?"在当前应用页面读到明确的已签到状态；没有核验服务端记录。":"当前应用页面已显示已签到，本次未重复点击。",true);return;}
                    if(!clicked){
                        List<AccessibilityNodeInfo> choices=screen.actions;
                        if(choices.size()>1){finish("出现多个可见签到入口，无法确定这次应使用哪一个，未点击。请亲自选择。",false);return;}
                        if(choices.size()==1){
                            if(!claimed){if(!NativeCheckins.claimClick(this,target)){finish("今天已有签到尝试，或记录无法安全保存；未重复点击。",false);return;}claimed=true;}
                            AccessibilityNodeInfo button=choices.get(0);
                            if(!button.performAction(AccessibilityNodeInfo.ACTION_CLICK)){finish("系统没有接受签到控件操作，未确认完成。今天不重复尝试。",false);return;}
                            // One click maximum. If this is only a navigation entry, wait for proof,
                            // never improvise another click or a promotion/claim flow.
                            clicked=true;
                        }
                    }
                }catch(IllegalStateException unreadable){finish("可见界面无法完整核对，已停止，未宣称签到成功。",false);return;}
                finally{for(AccessibilityNodeInfo button:screen.actions)button.recycle();}
            }
        }finally{root.recycle();}
        main.removeCallbacks(poll);main.postDelayed(poll,400);
    }
    private final class Screen {int count;boolean blocked,confirmed;final List<AccessibilityNodeInfo> actions=new ArrayList<>();}
    private void collect(AccessibilityNodeInfo node,Screen screen,int depth){
        if(++screen.count>1800||depth>45)throw new IllegalStateException("bounded");
        if(!node.isVisibleToUser())return;
        String text=label(node);
        if(node.isPassword()||blocked(text))screen.blocked=true;
        if(confirmed(text))screen.confirmed=true;
        if(action(text)){
            AccessibilityNodeInfo candidate=clickable(node,text);
            if(candidate!=null){boolean duplicate=false;for(AccessibilityNodeInfo old:screen.actions)if(old.equals(candidate))duplicate=true;if(duplicate)candidate.recycle();else screen.actions.add(candidate);}
        }
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo child=node.getChild(i);if(child!=null)try{collect(child,screen,depth+1);}finally{child.recycle();}}
    }
    private AccessibilityNodeInfo clickable(AccessibilityNodeInfo node,String expected){
        AccessibilityNodeInfo current=AccessibilityNodeInfo.obtain(node);
        for(int i=0;current!=null&&i<2;i++){
            String value=label(current);
            if(i>0&&(!value.isEmpty()&&!expected.equals(value)||current.getChildCount()>3)){current.recycle();return null;}
            if(current.isClickable()&&current.isEnabled()&&current.isVisibleToUser()&&target.contentEquals(current.getPackageName()==null?"":current.getPackageName()))return current;
            AccessibilityNodeInfo parent=current.getParent();current.recycle();current=parent;
        }
        if(current!=null)current.recycle();return null;
    }
    private static String label(AccessibilityNodeInfo node){CharSequence text=node.getText();if(text==null||text.toString().trim().isEmpty())text=node.getContentDescription();return text==null?"":text.toString().trim();}
    static boolean confirmed(String text){return Arrays.asList("已签到","今日已签到","今天已签到","签到成功").contains(text);}
    static boolean action(String text){return Arrays.asList("签到","立即签到","每日签到").contains(text);}
    static boolean blocked(String text){
        if(text==null)return false;
        for(String word:new String[]{"验证码","输入密码","支付密码","确认付款","确认支付","立即支付","人脸验证","指纹验证","登录账号","登录帐号","手机号登录","短信登录","扫码登录","安全验证"})if(text.contains(word))return true;
        String lower=text.toLowerCase(java.util.Locale.ROOT);for(String word:new String[]{"verification code","password","confirm payment","pay now","sign in","log in"})if(lower.contains(word))return true;
        return text.equals("登录")||text.equals("授权登录");
    }
    private void finish(String message,boolean success){
        String pkg=target;target=null;main.removeCallbacks(poll);
        if(pkg!=null){NativeCheckins.record(this,pkg,(success?"已读回：":"未确认：")+message);NativeCheckins.notifyPending(this);}
    }
    @Override public void onInterrupt(){finish("系统中断了签到服务，未确认完成。",false);}
    @Override public void onDestroy(){finish("签到服务已关闭，未确认完成。",false);if(live==this)live=null;super.onDestroy();}
}
