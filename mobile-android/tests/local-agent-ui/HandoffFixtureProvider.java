package local.ai.anywhere.qa;

import android.content.ContentProvider;
import android.content.ContentValues;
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
    public static final Uri URI=Uri.parse("content://local.ai.anywhere.qa.handoff");
    private static SharedPreferences prefs(Context context){return context.getSharedPreferences("handoff-fixture",Context.MODE_PRIVATE);}
    @Override public boolean onCreate(){return true;}
    @Override public synchronized Bundle call(String method,String nonce,Bundle extras){
        requireEmulator();
        if(getContext().getPackageManager().checkSignatures(Binder.getCallingUid(),getContext().getApplicationInfo().uid)!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("Same-signed isolated QA caller required");
        if(nonce==null||!nonce.matches("[a-f0-9]{32}"))throw new IllegalArgumentException("QA nonce required");
        SharedPreferences state=prefs(getContext());
        if("begin".equals(method)){if(!state.edit().clear().putString("nonce",nonce).commit())throw new IllegalStateException("Fixture reset failed");}
        else {
            if(!nonce.equals(state.getString("nonce","")))throw new IllegalArgumentException("Inactive QA nonce");
            if("clear".equals(method)){if(!state.edit().clear().commit())throw new IllegalStateException("Fixture clear failed");}
            else if(!"status".equals(method))throw new IllegalArgumentException("Unknown fixture method");
        }
        Bundle result=new Bundle();result.putInt("count",state.getInt("count",0));result.putBoolean("foreground",state.getBoolean("foreground",false));
        result.putString("action",state.getString("action",""));result.putString("type",state.getString("type",""));result.putString("text",state.getString("text",""));
        result.putString("component",state.getString("component",""));result.putString("package",getContext().getPackageName());result.putInt("pid",Process.myPid());
        return result;
    }
    static void record(Context context,Intent intent){
        requireEmulator();SharedPreferences state=prefs(context);if(state.getString("nonce","").isEmpty())return;
        CharSequence text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(!state.edit().putInt("count",state.getInt("count",0)+1).putString("action",intent.getAction()==null?"":intent.getAction())
                .putString("type",intent.getType()==null?"":intent.getType()).putString("text",text==null?"":text.toString())
                .putString("component",context.getPackageName()+"/"+HandoffFixtureActivity.class.getName()).commit())throw new IllegalStateException("Fixture receipt failed");
    }
    static void foreground(Context context,boolean active){if(!prefs(context).getString("nonce","").isEmpty())prefs(context).edit().putBoolean("foreground",active).commit();}
    private static void requireEmulator(){if(!(Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish")))throw new SecurityException("Isolated AVD fixture only");}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){throw new UnsupportedOperationException();}
    @Override public String getType(Uri uri){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
}
