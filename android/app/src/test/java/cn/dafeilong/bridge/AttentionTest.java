package cn.dafeilong.bridge;
import android.app.NotificationManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class AttentionTest{
    @Test public void channelIsSilentAndVibratesOnce(){
        var nm=Attention.channel(RuntimeEnvironment.getApplication());
        var ch=nm.getNotificationChannel(Attention.CHANNEL);
        assertEquals(NotificationManager.IMPORTANCE_HIGH,ch.getImportance());
        assertNull(ch.getSound());
        assertTrue(ch.shouldVibrate());
        assertArrayEquals(new long[]{0,Attention.PULSE_MS},ch.getVibrationPattern());
    }
}
