package local.ai.anywhere.qa;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;

/** Test-only, same-signature receipt channel. Stores synthetic intents only while a nonce is active. */
public final class HandoffFixtureProvider extends ContentProvider {
    public static final String PACKAGE="local.ai.anywhere.localagentqa",LABEL="AI Anywhere QA 接收器";
    public static final String ALTERNATE="local.ai.anywhere.qa.AlternateShare",ALTERNATE_LABEL="AI Anywhere QA 备选分享入口";
    public static final String LAUNCHER="local.ai.anywhere.qa.AlternateLauncher";
    public static final String LINK="local.ai.anywhere.qa.AlternateLink",LINK_LABEL="AI Anywhere QA 备选链接入口";
    public static final String LINK_HOST="links.ai-anywhere-qa.invalid";
    public static final Uri URI=Uri.parse("content://local.ai.anywhere.qa.handoff");
    private static SharedPreferences prefs(Context context){return context.getSharedPreferences("handoff-fixture",Context.MODE_PRIVATE);}
    @Override public boolean onCreate(){return true;}
    @Override public synchronized Bundle call(String method,String nonce,Bundle extras){
        requireEmulator();
        if(getContext().getPackageManager().checkSignatures(Binder.getCallingUid(),getContext().getApplicationInfo().uid)!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("Same-signed isolated QA caller required");
        if(nonce==null||!nonce.matches("[a-f0-9]{32}"))throw new IllegalArgumentException("QA nonce required");
        SharedPreferences state=prefs(getContext());
        if("begin".equals(method)){restoreAliases(getContext(),state);if(!state.edit().clear().putString("nonce",nonce).commit())throw new IllegalStateException("Fixture reset failed");}
        else {
            if(!nonce.equals(state.getString("nonce","")))throw new IllegalArgumentException("Inactive QA nonce");
            if("clear".equals(method)){restoreAliases(getContext(),state);if(!state.edit().clear().commit())throw new IllegalStateException("Fixture clear failed");}
            else if("enable_share_alias".equals(method))enableAlias(getContext(),state,ALTERNATE,"alias_original");
            else if("restore_share_alias".equals(method))restoreAlias(getContext(),state,ALTERNATE,"alias_original");
            else if("enable_launch_alias".equals(method))enableAlias(getContext(),state,LAUNCHER,"launcher_original");
            else if("restore_launch_alias".equals(method))restoreAlias(getContext(),state,LAUNCHER,"launcher_original");
            else if("enable_link_alias".equals(method))enableAlias(getContext(),state,LINK,"link_original");
            else if("restore_link_alias".equals(method))restoreAlias(getContext(),state,LINK,"link_original");
            else if(!"status".equals(method))throw new IllegalArgumentException("Unknown fixture method");
        }
        Bundle result=new Bundle();result.putInt("count",state.getInt("count",0));result.putBoolean("foreground",state.getBoolean("foreground",false));
        result.putString("action",state.getString("action",""));result.putString("type",state.getString("type",""));result.putString("text",state.getString("text",""));
        result.putString("component",state.getString("component",""));result.putString("package",getContext().getPackageName());result.putInt("pid",Process.myPid());
        result.putString("uri",state.getString("uri",""));result.putBoolean("browsable",state.getBoolean("browsable",false));result.putString("user",state.getString("user",""));
        result.putInt("alias_state",getContext().getPackageManager().getComponentEnabledSetting(new ComponentName(PACKAGE,ALTERNATE)));
        result.putInt("launch_alias_state",getContext().getPackageManager().getComponentEnabledSetting(new ComponentName(PACKAGE,LAUNCHER)));
        result.putInt("link_alias_state",getContext().getPackageManager().getComponentEnabledSetting(new ComponentName(PACKAGE,LINK)));
        return result;
    }
    private static void enableAlias(Context context,SharedPreferences state,String name,String key){ComponentName alias=new ComponentName(PACKAGE,name);PackageManager packages=context.getPackageManager();if(!state.contains(key)&&!state.edit().putInt(key,packages.getComponentEnabledSetting(alias)).commit())throw new IllegalStateException("Fixture alias state not saved");packages.setComponentEnabledSetting(alias,PackageManager.COMPONENT_ENABLED_STATE_ENABLED,PackageManager.DONT_KILL_APP);}
    private static void restoreAliases(Context context,SharedPreferences state){restoreAlias(context,state,ALTERNATE,"alias_original");restoreAlias(context,state,LAUNCHER,"launcher_original");restoreAlias(context,state,LINK,"link_original");}
    private static void restoreAlias(Context context,SharedPreferences state,String name,String key){if(state.contains(key)){context.getPackageManager().setComponentEnabledSetting(new ComponentName(PACKAGE,name),state.getInt(key,PackageManager.COMPONENT_ENABLED_STATE_DEFAULT),PackageManager.DONT_KILL_APP);if(!state.edit().remove(key).commit())throw new IllegalStateException("Fixture alias restore not saved");}}
    static void record(Context context,Intent intent){
        requireEmulator();SharedPreferences state=prefs(context);if(state.getString("nonce","").isEmpty())return;
        Uri data=intent.getData();
        if(Intent.ACTION_VIEW.equals(intent.getAction())&&(data==null||!"https".equals(data.getScheme())||!LINK_HOST.equals(data.getHost())||data.getPath()==null||!data.getPath().startsWith("/fixture/")))throw new SecurityException("Only synthetic fixture links may be recorded");
        CharSequence text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(!state.edit().putInt("count",state.getInt("count",0)+1).putString("action",intent.getAction()==null?"":intent.getAction())
                .putString("type",intent.getType()==null?"":intent.getType()).putString("text",text==null?"":text.toString())
                .putString("uri",data==null?"":data.toString()).putBoolean("browsable",intent.hasCategory(Intent.CATEGORY_BROWSABLE)).putString("user",Process.myUserHandle().toString())
                .putString("component",intent.getComponent()==null?context.getPackageName()+"/"+HandoffFixtureActivity.class.getName():intent.getComponent().flattenToString()).commit())throw new IllegalStateException("Fixture receipt failed");
    }
    static void foreground(Context context,boolean active){if(!prefs(context).getString("nonce","").isEmpty())prefs(context).edit().putBoolean("foreground",active).commit();}
    private static void requireEmulator(){if(!(Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish")))throw new SecurityException("Isolated AVD fixture only");}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){throw new UnsupportedOperationException();}
    @Override public String getType(Uri uri){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
}
