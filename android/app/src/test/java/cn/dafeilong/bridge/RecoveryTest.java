package cn.dafeilong.bridge;

import android.app.KeyguardManager;
import android.os.*;
import android.accessibilityservice.AccessibilityService;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class RecoveryTest {
    private Bridge bridge;
    private Touch touch;
    private Wire wire;
    private final ExecutorService commands=Executors.newSingleThreadExecutor();

    @Before public void start(){
        bridge=Robolectric.buildService(Bridge.class).create().get();
        touch=Robolectric.buildService(Touch.class).create().get();
        touch.onServiceConnected();
        shadowOf(touch).setWindows(List.of());
        shadowOf(touch).setRootInActiveWindow(null);
        shadowOf(touch).setTakeScreenshotErrorCode(1);
        shadowOf(bridge.getSystemService(PowerManager.class)).setIsInteractive(true);
        wire=new Wire(bridge,"https://test.invalid","0".repeat(64),"1".repeat(64));
        ReflectionHelpers.setField(bridge,"wire",wire);
        ReflectionHelpers.setField(bridge,"assist",true);
        AppScope.save(bridge,Set.of("com.android.settings"),true);
    }
    @After public void cleanup(){
        commands.shutdownNow();wire.close();Touch.active=null;
    }
    private JSONObject run(String op)throws Exception{
        JSONObject q=new JSONObject().put("op",op),out=new JSONObject();
        Future<?> result=commands.submit(()->{
            try{bridge.execute(q,out,()->true);}
            catch(Touch.Refusal e){out.put("ok",false).put("error",e.getMessage());}
            return null;
        });
        for(int i=0;i<500&&!result.isDone();i++){
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        result.get(1,TimeUnit.SECONDS);
        return out;
    }
    @Test public void missingWindowDoesNotBlockBackOrFabricateAFrame()throws Exception{
        assertEquals("NO_ACCESSIBLE_WINDOW",run("state").getString("error"));
        var answer=run("back");
        assertTrue(answer.toString(),answer.getBoolean("dispatched"));
        assertEquals("back_accepted",answer.getString("systemFeedback"));
        assertEquals("NO_ACCESSIBLE_WINDOW",answer.getString("observationError"));
        assertFalse(answer.has("frame"));
        assertEquals(List.of(AccessibilityService.GLOBAL_ACTION_BACK),shadowOf(touch).getGlobalActionsPerformed());
        AppScope.save(bridge,Set.of("com.android.settings"));
        assertTrue(run("back").getBoolean("dispatched"));
        AppScope.save(bridge,Set.of());
        assertFalse(run("back").optBoolean("dispatched"));
        assertEquals(2,shadowOf(touch).getGlobalActionsPerformed().size());
    }
    @Test public void pauseLockRebindAndResumeKeepStatusAvailable()throws Exception{
        var power=shadowOf(bridge.getSystemService(PowerManager.class));
        var guard=shadowOf(bridge.getSystemService(KeyguardManager.class));
        power.setIsInteractive(false);
        assertTrue(run("status").getBoolean("screenPaused"));
        assertEquals("SCREEN_PAUSED",run("back").getString("error"));
        power.setIsInteractive(true);guard.setKeyguardLocked(true);
        assertEquals("SCREEN_PAUSED",run("back").getString("error"));
        guard.setKeyguardLocked(false);Touch.active=null;
        assertFalse(run("status").getBoolean("accessibilityReady"));
        assertEquals("ACCESSIBILITY_RECONNECTING",run("back").getString("error"));
        assertTrue(shadowOf(touch).getGlobalActionsPerformed().isEmpty());
        touch.onServiceConnected();
        var status=run("status");
        assertTrue(status.getBoolean("accessibilityReady"));
        assertFalse(status.getBoolean("screenPaused"));
        assertEquals("accessibility",status.getString("captureMode"));
        assertTrue(run("back").getBoolean("dispatched"));
    }
    @Test public void blockedLaunchReturnsUnknownWithoutRepeating()throws Exception{
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        var count=new java.util.concurrent.atomic.AtomicInteger();
        try{
            var result=commands.submit(()->touch.sendLaunch(()->{
                count.incrementAndGet();started.countDown();
                while(release.getCount()!=0)try{release.await();}catch(InterruptedException ignored){}
                return "launch_requested";
            },250));
            assertTrue(started.await(2,TimeUnit.SECONDS));
            assertEquals("launch_pending",result.get(2,TimeUnit.SECONDS));
            assertTrue(run("status").getBoolean("launchPending"));
            assertEquals("LAUNCH_IN_PROGRESS",assertThrows(Touch.Refusal.class,
                ()->touch.sendLaunch(()->"duplicate",20)).getMessage());
            assertEquals(1,count.get());
        }finally{release.countDown();}
    }
    @Test public void validHoldAndTwoFingerPathsReachAndroid()throws Exception{
        shadowOf(touch).setCanDispatchGestures(true);
        var page=touch.read(AppScope.current(bridge),false,0,false);
        String[] gestures={"{op:hold,x:20,y:50,ms:850}",
            "{op:gesture,strokes:[{ms:650,points:[[10,30],[20,40]]},{ms:650,points:[[110,30],[90,40]]}]}"};
        for(int n=0;n<gestures.length;n++){
            JSONObject q=new JSONObject(gestures[n]);
            var result=commands.submit(()->touch.act(q,page));
            for(int i=0;i<200&&shadowOf(touch).getGesturesDispatched().size()<=n&&!result.isDone();i++)Thread.sleep(5);
            if(result.isDone())fail(result.get());
            var dispatch=shadowOf(touch).getGesturesDispatched().get(n);
            assertEquals(n+1,dispatch.description().getStrokeCount());
            assertEquals(n==0?850:650,dispatch.description().getStroke(0).getDuration());
            dispatch.callback().onCompleted(dispatch.description());
            assertEquals("gesture_completed",result.get(1,TimeUnit.SECONDS));
        }
    }
}
