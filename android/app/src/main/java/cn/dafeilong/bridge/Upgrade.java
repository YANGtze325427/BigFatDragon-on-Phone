package cn.dafeilong.bridge;

import android.content.*;

public final class Upgrade extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent intent){
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))resume(c,true);
    }
    static void resume(Context c,boolean updating){
        if(Bridge.running||!Binding.resumeAllowed(c,updating)||Touch.disabled(c))return;
        try{
            c.startForegroundService(new Intent(c,Bridge.class).setAction(Bridge.RESUME)
                .putExtra("update",updating));
        }catch(RuntimeException e){
            android.util.Log.w("DafeilongBridge","Resume failed: "+e.getClass().getSimpleName());
            Bridge.status="自动恢复失败 · "+e.getClass().getSimpleName();
        }
    }
}
