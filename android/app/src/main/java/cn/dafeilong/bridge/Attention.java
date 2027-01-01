package cn.dafeilong.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.os.Vibrator;
import android.os.VibrationEffect;
import android.os.VibrationAttributes;
import android.media.AudioAttributes;
import android.os.VibratorManager;
import org.json.JSONObject;
import org.json.JSONException;

/** A distinct silent notification with one vibration when the owner must act. */
final class Attention {
    static final String CHANNEL="dragon_attention";
    static final int ID=311;
    static final long PULSE_MS=480;
    static final long STRONG_MS=750;
    private static volatile long lastAt;
    static Vibrator vibrator(Context context){
        if(Build.VERSION.SDK_INT>=31){
            VibratorManager manager=context.getSystemService(VibratorManager.class);
            return manager==null?null:manager.getDefaultVibrator();
        }
        return context.getSystemService(Vibrator.class);
    }
    static NotificationManager channel(Context context){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel ch=new NotificationChannel(CHANNEL,"龙龙需要你",NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("需要你亲手操作时提醒一次");
        ch.setSound(null,null);
        ch.setVibrationPattern(new long[]{0,PULSE_MS});
        manager.createNotificationChannel(ch);
        return manager;
    }
    static void describe(Context context,JSONObject out)throws JSONException{
        Vibrator v=vibrator(context);
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        NotificationChannel ch=nm.getNotificationChannel(CHANNEL);
        out.put("attentionSupported",v!=null&&v.hasVibrator()).put("attentionAt",lastAt)
           .put("attentionNotificationsEnabled",nm.areNotificationsEnabled())
           .put("attentionChannelEnabled",ch!=null&&ch.getImportance()!=NotificationManager.IMPORTANCE_NONE)
           .put("attentionChannelVibrates",ch!=null&&ch.shouldVibrate());
    }
    static void pulse(Context context,JSONObject q,JSONObject out)throws Exception{
        Vibrator v=vibrator(context);
        if(v==null||!v.hasVibrator())throw new Touch.Refusal("NO_VIBRATOR");
        String mode=q.optString("mode","haptic");
        if(mode.equals("strong")){
            // A message from the remote assistant is a communication request.
            // Explicit amplitude and duration rather than the tiny built-in confirm effect.
            VibrationEffect effect=VibrationEffect.createOneShot(STRONG_MS,
                v.hasAmplitudeControl()?255:VibrationEffect.DEFAULT_AMPLITUDE);
            if(Build.VERSION.SDK_INT>=33)
                v.vibrate(effect,VibrationAttributes.createForUsage(VibrationAttributes.USAGE_COMMUNICATION_REQUEST));
            else v.vibrate(effect,new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            lastAt=System.currentTimeMillis();
            out.put("ok",true).put("feedback","strong_vibration_requested").put("durationMs",STRONG_MS)
                .put("amplitudeControl",v.hasAmplitudeControl()).put("attentionAt",lastAt);
            return;
        }
        if(!mode.equals("notification")&&DesktopPet.attentionHaptic()){
            lastAt=System.currentTimeMillis();
            out.put("ok",true).put("feedback","pet_haptic_requested").put("attentionAt",lastAt);
            return;
        }
        NotificationManager nm=channel(context);
        NotificationChannel ch=nm.getNotificationChannel(CHANNEL);
        if(!nm.areNotificationsEnabled()||ch.getImportance()==NotificationManager.IMPORTANCE_NONE)
            throw new Touch.Refusal("ATTENTION_NOTIFICATIONS_DISABLED");
        if(!ch.shouldVibrate())throw new Touch.Refusal("ATTENTION_VIBRATION_DISABLED");
        String text=q.optString("text","有一步需要你亲手点一下，看看当前手机屏幕。");
        Notification notice=new Notification.Builder(context,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("龙龙需要你点一下")
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(120000)
            .build();
        // Same ID keeps one current request, and every explicit call alerts again.
        nm.notify(ID,notice);
        lastAt=System.currentTimeMillis();
        out.put("ok",true).put("feedback","attention_notification_posted").put("durationMs",PULSE_MS).put("attentionAt",lastAt)
           .put("notificationActive",java.util.Arrays.stream(nm.getActiveNotifications()).anyMatch(n->n.getId()==ID));
    }
}
