package cn.dafeilong.bridge;

import android.content.res.Configuration;
import android.os.*;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import java.time.Duration;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36,qualifiers="zh-rCN-w360dp-h799dp-port-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlacementTest {
    @Before public void isolateJournal(){PetJournalTest.isolateApplication();}
    @Test public void longRunAtEdgesAndCornersAlwaysSettlesInsideInsets(){
        var random=new java.util.Random(27019);
        int shots=0;
        for(int w:new int[]{320,411,820})for(int h:new int[]{280,720,1180})
            for(float d:new float[]{1,2.625f,4f})for(int fps:new int[]{24,60,120}){
                PetMotion m=new PetMotion(d);m.limits(10*d,54*d,(w-118)*d,(h-185)*d);
                for(int j=0;j<48;j++){
                    m.restore((j%2==0)?0:1,(j%4<2)?0:1,0);
                    m.grab(10);
                    float dx=(random.nextFloat()-.5f)*17000*d;
                    float dy=j%8==0?-2400*d:(random.nextFloat()-.5f)*17000*d;
                    m.launch(dx,dy,20);
                    for(int i=0;i<fps*8&&!m.sleeping;i++){
                        m.advance(1f/fps,20+i*1000L/fps);
                        assertTrue(m.x>=m.left&&m.x<=m.right&&m.y>=m.top&&m.y<=m.bottom);
                        assertTrue(Float.isFinite(m.vx)&&Float.isFinite(m.vy));
                    }
                    assertTrue(m.sleeping);assertEquals(m.bottom,m.y,.001f);
                    shots++;
                }
            }
        assertEquals(3888,shots);
    }
    @Test public void slidingOnFloorIsNotALanding(){
        PetMotion m=new PetMotion(1);m.limits(0,0,360,730);m.restore(.5f,1,0);
        m.grab(20);m.drag(315,730,66);m.release(66);
        for(int i=1;i<=240;i++)m.advance(1f/60,i*17+66);
        assertTrue(m.sleeping);assertTrue(m.bounces>0);
        assertEquals(0,m.landings);assertEquals(0,m.floorRebounds);
    }
    @Test public void slowPlacementAndPauseIgnoreOldVelocity(){
        for(float density:new float[]{1f,2.75f,4f})for(int hz:new int[]{30,60,90,120,144}){
            PetMotion m=new PetMotion(density);
            m.limits(0,0,252*density,620*density);m.restore(.5f,1,0);m.grab(5);
            for(int i=1;i<=hz;i++){
                float u=i/(float)hz;
                m.drag((126-36*u)*density,(620-530*(1-(1-u)*(1-u)*(1-u)))*density,5+Math.round(1000*u));
            }
            m.release(1005);assertTrue(m.sleeping);assertFalse(m.held);
            assertEquals(90*density,m.y,.001f);
            m.grab(1100);m.drag(180*density,35*density,1130);
            // A long pause may have no motion events and a little jitter on UP.
            m.drag(181*density,36*density,1350);m.release(1350);
            for(int i=0;i<hz*6;i++)m.advance(1f/hz,1350+1000L*i/hz);
            assertTrue(m.sleeping);assertEquals("idle",m.phase);assertEquals(0,m.landings);
            assertEquals(36*density,m.y,.001f);assertEquals(0,m.vy,0);
        }
    }
    @Test public void intentionalMotionFromHighPlacementFallsAndBounces(){
        for(int hz:new int[]{30,60,90,120}){
            PetMotion m=new PetMotion(3);m.limits(0,70,756,1880);m.restore(.5f,.035f,1);
            m.grab(100);m.drag(350,200,130);m.drag(350,385,160);m.release(168);
            assertFalse(m.sleeping);assertEquals("fall",m.phase);assertTrue(m.vy>0);
            boolean bounce=false;
            for(int i=1;i<hz*4;i++){
                m.advance(1f/hz,168+i*1000L/hz);bounce|=m.vy<0;
                assertTrue(m.y>=m.top&&m.y<=m.bottom);
            }
            assertTrue(bounce&&m.sleeping);assertEquals(1,m.landings);assertEquals(1880,m.y,0);
            m.grab(5000);m.drag(410,1740,5030);m.drag(585,1540,5070);m.release(5070);
            assertEquals("toss",m.phase);assertTrue(m.vy<0&&m.vx>0);
            assertTrue(Math.hypot(m.vx,m.vy)<=6900.01);
        }
    }
    @Test public void quietReleaseAndShortFlickHaveDistinctResults(){
        PetMotion m=new PetMotion(2);
        m.limits(0,0,650,1300);m.restore(.5f,1,1);
        m.grab(20);m.drag(270,150,50);m.drag(270,150,201);m.release(201);
        assertTrue(m.sleeping);assertEquals(150,m.y,0);
        m.grab(250);m.drag(290,215,280);m.drag(290,215,340);m.release(340);
        assertFalse(m.sleeping);assertEquals("fall",m.phase);
    }
    @Test public void releaseDuringSteadyMotionStillThrows(){
        PetMotion m=new PetMotion(2);m.limits(0,0,600,1300);m.restore(.25f,.2f,10);
        m.grab(50);
        for(int i=1;i<=30;i++)m.drag(150,260+4*i,50+20*i);
        m.release(650);assertEquals("fall",m.phase);assertFalse(m.sleeping);
        assertEquals(200,m.vy,1);
    }
    @Test public void fractionsSurviveInsetsRotationAndNarrowWindows(){
        PetMotion m=new PetMotion(3);m.limits(12,80,792,1840);m.restore(.25f,.20f,10);
        float x=m.xRatio(),y=m.yRatio();
        m.limits(110,20,1970,680);m.restore(x,y,300);
        assertEquals(575,m.x,.01f);assertEquals(152,m.y,.01f);
        m.limits(12,80,792,1840);m.restore(x,y,340);
        assertEquals(207,m.x,.01f);assertEquals(432,m.y,.01f);
        m.limits(10,11,5,6);m.restore(x,y,400);
        assertEquals(10,m.x,0);assertEquals(11,m.y,0);
        assertTrue(Float.isFinite(m.xRatio())&&Float.isFinite(m.yRatio()));
    }
    private static void waitMs(int ms){shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    private static void event(DesktopPet p,long down,int type,float x,float y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),type,x,y,0);
        try{assertTrue(p.onTouchEvent(e));}finally{e.recycle();}
    }
    private static DesktopPet pet(){return ReflectionHelpers.getStaticField(DesktopPet.class,"instance");}
    private static PetMotion body(){return ReflectionHelpers.getField(pet(),"body");}
    private static Touch restart(){
        Touch t=Robolectric.buildService(Touch.class).create().get();
        shadowOf(t.getSystemService(PowerManager.class)).setIsInteractive(true);
        Bridge.running=Bridge.paired=true;t.onServiceConnected();waitMs(80);assertNotNull(pet());return t;
    }
    private static void placeHigh()throws Exception{
        JSONObject d=new JSONObject();DesktopPet.describe(d);
        int x=d.getInt("petX"),y=d.getInt("petY");long down=SystemClock.uptimeMillis();
        event(pet(),down,MotionEvent.ACTION_DOWN,x,y);waitMs(30);
        event(pet(),down,MotionEvent.ACTION_MOVE,428,445);waitMs(180);
        event(pet(),down,MotionEvent.ACTION_UP,428,445);waitMs(400);
        DesktopPet.describe(d);assertEquals(428,d.getInt("petX"));assertEquals(445,d.getInt("petY"));
        assertEquals(0,d.getInt("petLandings"));assertTrue(body().sleeping);
    }
    @After public void end(){Bridge.running=Bridge.paired=false;DesktopPet.sync();Touch.active=null;}
    @Test public void pinSurvivesAppChangeWakeReconnectAndNewService()throws Exception{
        Touch t=restart();placeHigh();
        float x=body().xRatio(),y=body().yRatio();assertTrue(y<.3f);
        var e=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        for(String pkg:new String[]{"com.android.launcher","org.example.demo"}){
            e.setPackageName(pkg);DesktopPet.changed(e);waitMs(530);
            assertEquals(x,body().xRatio(),.0001f);assertEquals(y,body().yRatio(),.0001f);
        }
        var power=shadowOf(t.getSystemService(PowerManager.class));
        power.setIsInteractive(false);DesktopPet.sync();assertNull(pet());
        power.setIsInteractive(true);DesktopPet.sync();waitMs(100);
        assertEquals(x,body().xRatio(),.0001f);assertEquals(y,body().yRatio(),.0001f);
        Bridge.running=false;DesktopPet.sync();assertNull(pet());
        Bridge.running=true;DesktopPet.sync();waitMs(100);
        assertEquals(y,body().yRatio(),.0001f);
        DesktopPet previous=pet();restart();assertNotSame(previous,pet());
        assertEquals(x,body().xRatio(),.0001f);assertEquals(y,body().yRatio(),.0001f);
        assertTrue(body().sleeping);assertEquals("idle",body().phase);
    }
    @Test public void canceledDragAndInterruptedRotationReturnToStablePosition()throws Exception{
        Touch t=restart();placeHigh();
        float x=body().xRatio(),y=body().yRatio();
        for(boolean rotate:new boolean[]{false,true}){
            long down=SystemClock.uptimeMillis();
            event(pet(),down,MotionEvent.ACTION_DOWN,428,445);waitMs(30);
            event(pet(),down,MotionEvent.ACTION_MOVE,775,1400);waitMs(20);
            assertTrue(body().held);
            if(rotate)pet().onConfigurationChanged(new Configuration(t.getResources().getConfiguration()));
            else event(pet(),down,MotionEvent.ACTION_CANCEL,780,1410);
            waitMs(600);assertFalse(body().held);assertTrue(body().sleeping);
            assertEquals(x,body().xRatio(),.0001f);assertEquals(y,body().yRatio(),.0001f);
            JSONObject d=new JSONObject();DesktopPet.describe(d);
            assertEquals(0,d.getInt("petPokes"));assertEquals(0,d.getInt("petOpens"));assertEquals(0,d.getInt("petLandings"));
        }
    }
    @Test public void actualDownwardFlickReplacesPinOnlyOnLanding()throws Exception{
        Touch t=restart();placeHigh();
        var pref=t.getSharedPreferences("dragon",0);
        float savedY=pref.getFloat("y",-1);assertTrue(savedY>0&&savedY<.3f);
        long down=SystemClock.uptimeMillis();
        event(pet(),down,MotionEvent.ACTION_DOWN,428,445);waitMs(24);
        event(pet(),down,MotionEvent.ACTION_MOVE,450,535);waitMs(28);
        event(pet(),down,MotionEvent.ACTION_UP,470,686);
        assertEquals("fall",body().phase);assertFalse(body().sleeping);
        assertEquals(savedY,pref.getFloat("y",-1),0);
        waitMs(3000);assertTrue(body().sleeping);assertEquals(1,body().landings);
        assertTrue(body().bounces>0);assertEquals(1,pref.getFloat("y",-1),.001f);
        int count=body().floorRebounds;assertTrue(count>0);
        restart();assertEquals(body().bottom,body().y,.01f);
        JSONObject state=new JSONObject();PetJournal.describe(t,state);
        var totals=state.getJSONObject("petInbox").getJSONObject("totals");
        assertEquals(2,totals.getInt("lift"));assertEquals(1,totals.getInt("throw"));
        assertEquals(1,totals.getInt("land"));assertEquals(count,totals.getInt("rebound"));
    }
    @Test public void upgradeFromHorizontalOnlyUsesOriginalFloor(){
        Touch t=Robolectric.buildService(Touch.class).create().get();
        t.getSharedPreferences("dragon",0).edit().putFloat("x",.27f).remove("y").apply();
        restart();assertEquals(.27f,body().xRatio(),.0001f);assertEquals(body().bottom,body().y,0);
    }
    private static JSONObject windows()throws Exception{
        JSONObject state=new JSONObject();DesktopPet.describe(state);return state;
    }
    private static void verifyPair(Touch t)throws Exception{
        assertTrue(Bridge.running&&Bridge.paired);assertSame(t,Touch.active);
        DesktopPet p=pet();assertNotNull(p);
        BellyPatch patch=ReflectionHelpers.getField(p,"patch");
        for(android.view.View v:new android.view.View[]{p,patch}){
            assertTrue(v.isAttachedToWindow());assertNotNull(v.getParent());
            assertNotNull(v.getWindowToken());assertTrue(v.isShown());
        }
        var d=windows();assertTrue(d.toString(),d.getBoolean("petWindowAttached"));
        assertTrue(d.toString(),d.getBoolean("petWindowVisible"));
        assertEquals("shown",d.getString("petWindowState"));
        assertEquals(428,d.getInt("petX"));assertEquals(445,d.getInt("petY"));
    }
    private static void broadcast(Bridge b,String action){
        android.content.BroadcastReceiver screen=ReflectionHelpers.getField(b,"screen");
        screen.onReceive(b,new android.content.Intent(action));
    }
    @Test public void screenOnStillLockedNoPresentOrAccessibilityEventRecovers()throws Exception{
        Touch t=restart();placeHigh();verifyPair(t);
        Bridge b=Robolectric.buildService(Bridge.class).create().get();
        var power=shadowOf(t.getSystemService(PowerManager.class));
        var guard=shadowOf(t.getSystemService(android.app.KeyguardManager.class));
        int before=windows().getInt("petWindowCreates");
        DesktopPet old=pet();
        power.setIsInteractive(false);broadcast(b,android.content.Intent.ACTION_SCREEN_OFF);
        assertNull(pet());assertFalse(old.isAttachedToWindow());
        guard.setKeyguardLocked(true);guard.setIsDeviceLocked(true);
        power.setIsInteractive(true);broadcast(b,android.content.Intent.ACTION_SCREEN_ON);
        waitMs(950);assertNull(pet());
        guard.setKeyguardLocked(false);waitMs(4200);assertNull(pet());
        guard.setIsDeviceLocked(false);waitMs(4500); // no USER_PRESENT
        verifyPair(t);assertNotSame(old,pet());
        assertEquals(before+1,windows().getInt("petWindowCreates"));
    }
    @Test public void callReturnsViaWindowEventWithoutScreenOnAndDoesNotChurn()throws Exception{
        Touch t=restart();placeHigh();verifyPair(t);
        var e=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
        e.setPackageName("com.android.incallui");
        var power=shadowOf(t.getSystemService(PowerManager.class));
        power.setIsInteractive(false);t.onAccessibilityEvent(e);waitMs(450);assertNull(pet());
        int before=windows().getInt("petWindowCreates");
        power.setIsInteractive(true);e.setPackageName("com.android.launcher");
        for(int i=0;i<80;i++)t.onAccessibilityEvent(e);
        waitMs(390);verifyPair(t);
        var restored=pet();
        for(int i=0;i<80;i++){t.onAccessibilityEvent(e);waitMs(15);}
        waitMs(11000);verifyPair(t);assertSame(restored,pet());
        assertEquals(before+1,windows().getInt("petWindowCreates"));
    }
    @Test public void externalRemovalOfEitherWindowRestoresPairWithoutServiceRestart()throws Exception{
        Touch t=restart();placeHigh();
        var wm=t.getSystemService(android.view.WindowManager.class);
        for(boolean removePatch:new boolean[]{false,true}){
            DesktopPet old=pet();
            BellyPatch effect=ReflectionHelpers.getField(old,"patch");
            int before=windows().getInt("petWindowCreates");
            wm.removeViewImmediate(removePatch?effect:old);
            assertFalse(windows().getBoolean("petVisible"));
            waitMs(120);assertNull(pet());
            waitMs(1400);verifyPair(t);
            assertFalse(old.isAttachedToWindow());assertFalse(effect.isAttachedToWindow());
            assertNotSame(old,pet());assertEquals(before+1,windows().getInt("petWindowCreates"));
        }
    }
    @Test public void repeatedLossBacksOffAndExplicitStopCancelsPendingWork()throws Exception{
        Touch t=restart();placeHigh();
        var wm=t.getSystemService(android.view.WindowManager.class);
        wm.removeViewImmediate(pet());waitMs(700);verifyPair(t);
        wm.removeViewImmediate(pet());waitMs(100);
        for(int j=0;j<50;j++)DesktopPet.sync();
        waitMs(370);assertNull(pet());waitMs(640);verifyPair(t);
        wm.removeViewImmediate(pet());waitMs(90);
        int before=windows().getInt("petWindowCreates");
        Bridge.running=false;DesktopPet.sync();waitMs(12000);
        assertNull(pet());assertEquals(before,windows().getInt("petWindowCreates"));
    }
    @Test public void noScreenOrWindowEventsEventuallyRecoverAndReopenTriggersSync()throws Exception{
        Touch t=restart();placeHigh();
        var guard=shadowOf(t.getSystemService(android.app.KeyguardManager.class));
        guard.setKeyguardLocked(true);waitMs(10500);assertNull(pet());
        guard.setKeyguardLocked(false);waitMs(4400);verifyPair(t);
        guard.setKeyguardLocked(true);DesktopPet.sync();assertNull(pet());
        guard.setKeyguardLocked(false);
        var activity=Robolectric.buildActivity(MainActivity.class,
            new android.content.Intent(android.content.Intent.ACTION_APPLICATION_PREFERENCES)).create().start().resume();
        assertNotNull(pet());waitMs(300);verifyPair(t);
        activity.pause().stop().destroy();
    }
}
