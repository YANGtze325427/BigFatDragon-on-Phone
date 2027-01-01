package cn.dafeilong.bridge;

import android.app.Application;
import android.content.*;
import android.provider.Settings;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class BindingTest {
    private final Application app=RuntimeEnvironment.getApplication();
    @Test public void verifiesDeviceAndRelayTogether()throws Exception{
        String origin="https://test.invalid",key=Vault.random(32),controller=Vault.sha(Vault.random(32));
        String expected=Vault.sha(origin+"\n"+Vault.fingerprint(key)+"\n"+controller);
        assertEquals(controller,Binding.check(origin,key,controller,expected));
        assertThrows(Touch.Refusal.class,()->Binding.check(origin,Vault.random(32),controller,expected));
        assertThrows(Touch.Refusal.class,()->Binding.check(origin,key,Vault.random(32),expected));
        assertThrows(Touch.Refusal.class,()->Binding.check(origin,key,"",expected));
        assertThrows(Touch.Refusal.class,()->Binding.check("https://other.invalid",key,controller,expected));
    }
    @Test public void replacementNeedsPriorConsentAndStopsStayStopped()throws Exception{
        Assume.assumeFalse(BuildConfig.DEVICE_BINDING.isEmpty());
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            new ComponentName(app,Touch.class).flattenToString());
        Upgrade upgrade=new Upgrade();
        Intent update=new Intent(Intent.ACTION_MY_PACKAGE_REPLACED);
        upgrade.onReceive(app,update);
        assertNull(shadowOf(app).getNextStartedService());
        Binding.start(app);
        assertTrue(Binding.active(app));
        upgrade.onReceive(app,new Intent("irrelevant"));
        assertNull(shadowOf(app).getNextStartedService());
        upgrade.onReceive(app,update);
        Intent started=shadowOf(app).getNextStartedService();
        assertNotNull(started);
        assertEquals(Bridge.RESUME,started.getAction());assertTrue(started.getBooleanExtra("update",false));
        assertFalse(started.hasExtra("consent"));
        Upgrade.resume(app,false);
        assertFalse(shadowOf(app).getNextStartedService().getBooleanExtra("update",true));
        Binding.revoke(app);
        assertFalse(Binding.resumeAllowed(app,false));
        upgrade.onReceive(app,update);
        assertNull(shadowOf(app).getNextStartedService());
    }
    @Test public void disablingAccessibilityRevokesDormantSession()throws Exception{
        Assume.assumeFalse(BuildConfig.DEVICE_BINDING.isEmpty());
        Binding.start(app);
        var service=Robolectric.buildService(Touch.class).create().get();
        service.onServiceConnected();
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,"");
        assertTrue(Binding.active(app));
        service.onUnbind(new Intent());
        assertFalse(Binding.active(app));
    }
}
