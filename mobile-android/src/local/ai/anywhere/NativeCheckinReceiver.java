package local.ai.anywhere;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class NativeCheckinReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){
        if(intent==null)return;String action=intent.getAction();
        if(NativeCheckins.FIRE.equals(action)||Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                ||Intent.ACTION_TIME_CHANGED.equals(action)||Intent.ACTION_TIMEZONE_CHANGED.equals(action)){
            try{NativeCheckins.restore(context);if(NativeCheckins.FIRE.equals(action))NativeCheckinAccessibilityService.checkVisible();}
            catch(RuntimeException unavailable){/* The saved routine and prior receipts remain available. */}
        }
    }
}
