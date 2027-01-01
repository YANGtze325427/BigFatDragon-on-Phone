package cn.dafeilong.bridge;

import android.app.*;
import android.content.*;
import android.os.Build;

// User-initiated, visible assistance. The Android device and Dot authenticate
// independently. Only the public verifier for the controller reaches the APK.
final class Binding {
    private static final String PREFERENCES="assistance";
    static String check(String url,String key,String controller,String expected)throws Touch.Refusal{
        if(!controller.matches("[a-f0-9]{64}"))throw new Touch.Refusal("此安装包未配置云端绑定");
        String phone=Vault.fingerprint(key);
        if(!Vault.sha(url+"\n"+phone+"\n"+controller).equals(expected))
            throw new Touch.Refusal("请核对手机登记与中继地址");
        return controller;
    }
    static boolean active(Context c){
        var state=c.getSharedPreferences(PREFERENCES,0);
        return !BuildConfig.DEVICE_BINDING.isEmpty()
            &&BuildConfig.DEVICE_BINDING.equals(state.getString("active",""));
    }
    static void start(Context c)throws Touch.Refusal{
        if(!c.getSharedPreferences(PREFERENCES,0).edit().putString("active",BuildConfig.DEVICE_BINDING)
            .putLong("since",System.currentTimeMillis()).commit())throw new Touch.Refusal("保存连接状态失败");
    }
    static void revoke(Context c){
        if(!c.getSharedPreferences(PREFERENCES,0).edit().clear().commit())
            android.util.Log.e("DafeilongBridge","Could not persist stop");
    }
    static boolean resumeAllowed(Context c,boolean updating){
        if(!active(c))return false;
        long since=c.getSharedPreferences(PREFERENCES,0).getLong("since",0);
        try{
            var exits=c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(c.getPackageName(),0,8);
            for(var e:exits){
                if(e.getTimestamp()<since)break;
                if(e.getReason()==ApplicationExitInfo.REASON_USER_STOPPED||
                    (e.getReason()==ApplicationExitInfo.REASON_USER_REQUESTED&&
                    !(updating&&Build.VERSION.SDK_INT<34))){
                    revoke(c);return false;
                }
            }
        }catch(RuntimeException e){
            android.util.Log.w("DafeilongBridge","Exit history unavailable");return false;
        }
        return true;
    }
}
