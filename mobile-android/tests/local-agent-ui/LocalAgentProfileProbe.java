package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** No adopted identity: probe the public APIs from the normal application UID. */
public final class LocalAgentProfileProbe extends Instrumentation {
    private int profile,checks;private String stage="guard";
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);profile=Integer.parseInt(arguments.getString("profile","-1"));start();}
    @Override public void onStart(){Bundle report=new Bundle();try{
        LocalAgentCalendarSmoke.guard(this);check(profile>0,"script-created managed profile required");
        Activity activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        check(Process.myUid()>=10000,"normal application UID");LauncherApps launcher=activity.getSystemService(LauncherApps.class);
        List<UserHandle> users=launcher.getProfiles();check(users.size()==2,"exactly owner and script-created profile");UserHandle work=null;for(UserHandle user:users)if(!user.equals(Process.myUserHandle()))work=user;
        check(work!=null,"ordinary app can enumerate the managed profile");report.putInt("visible_profiles",users.size());
        UserHandle[] targets={Process.myUserHandle(),work};
        for(UserHandle user:targets){String suffix=Integer.toString(user.equals(Process.myUserHandle())?0:profile);stage="query_user_"+suffix;
            List<LauncherActivityInfo> matches=launcher.getActivityList(HandoffFixtureProvider.PACKAGE,user);
            check(matches.size()==1,"same fixture has one launcher entry in each profile");LauncherActivityInfo entry=matches.get(0);
            check(entry.getUser().equals(user)&&entry.getComponentName().getPackageName().equals(HandoffFixtureProvider.PACKAGE),"profile-bound launcher result");
            report.putString("label_user_"+suffix,entry.getLabel().toString());
            stage="launch_user_"+suffix;onMain(()->launcher.startMainActivity(entry.getComponentName(),user,null,null));
            awaitText("实际用户：UserHandle{"+suffix+"}",HandoffFixtureProvider.PACKAGE);report.putString("foreground_user_"+suffix,foreground(user,HandoffFixtureProvider.PACKAGE));
            LocalAgentCalendarSmoke.click(this,"返回 AI Anywhere");awaitPackage("local.ai.anywhere");
            stage="details_user_"+suffix;onMain(()->launcher.startAppDetailsActivity(entry.getComponentName(),user,null,null));
            awaitText(HandoffFixtureProvider.LABEL,"com.android.settings");report.putString("details_user_"+suffix,foreground(user,"com.android.settings"));
            LocalAgentCalendarSmoke.click(this,"Navigate up","向上导航");awaitPackage("local.ai.anywhere");
        }
        report.putBoolean("ordinary_launcher_api",true);report.putBoolean("adopted_shell_identity",false);report.putBoolean("ok",true);
    }catch(Throwable failure){report.putBoolean("ok",false);report.putString("stage",stage);for(int i=0;failure!=null&&i<5;i++,failure=failure.getCause())report.putString("error_"+i,failure.toString());}
    report.putInt("assertions",checks);report.putInt("profile_user",profile);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);}
    private String foreground(UserHandle user,String expected)throws Exception{
        int userId=user.equals(Process.myUserHandle())?0:profile;
        // Read-only shell evidence; shell never opens either target app or its details.
        try(ParcelFileDescriptor descriptor=getUiAutomation().executeShellCommand("dumpsys activity activities");InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(descriptor)){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int size;while((size=input.read(buffer))>=0)bytes.write(buffer,0,size);
            for(String line:bytes.toString("UTF-8").split("\n"))if(line.contains("mResumedActivity")&&line.contains("u"+userId+" ")&&line.contains(expected+"/")){check(true,"actual foreground activity belongs to requested user");return line.trim();}
        }throw new IllegalStateException("foreground user did not match "+userId+" "+expected);
    }
    private void awaitPackage(String expected){awaitText(null,expected);}
    private void awaitText(String text,String expected){long until=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<until){AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();if(root!=null&&expected.contentEquals(root.getPackageName())&&(text==null||contains(root,text))){check(true,"actual foreground UI "+expected+" "+text);return;}SystemClock.sleep(70);}throw new IllegalStateException("missing foreground UI "+expected+" "+text);}
    private static boolean contains(AccessibilityNodeInfo node,String text){if(node==null)return false;if(node.getText()!=null&&node.getText().toString().contains(text))return true;for(int i=0;i<node.getChildCount();i++)if(contains(node.getChild(i),text))return true;return false;}
    private void onMain(Runnable work)throws Exception{AtomicReference<Throwable> failed=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Throwable failure){failed.set(failure);}});if(failed.get()!=null)throw new Exception("ordinary LauncherApps call",failed.get());}
    private void check(boolean value,String message){checks++;if(!value)throw new IllegalStateException(message);}
}
