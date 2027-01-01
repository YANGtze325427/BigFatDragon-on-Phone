package cn.dafeilong.bridge;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import java.time.Duration;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36,qualifiers="zh-rCN-w360dp-h799dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PetTest {
    @Before public void isolateJournal(){PetJournalTest.isolateApplication();}
    @Test public void pokeIsOneShotAndUsesExactSheetTimeline()throws Exception{
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        PetArt.Clip clip=art.clips.get("poke");
        int[] expected={90,100,70,130,80,160,140,100,170,110,140,240};
        assertArrayEquals(expected,clip.durations);assertFalse(clip.loop);
        assertEquals(2304,clip.image.getWidth());assertEquals(208,clip.image.getHeight());
        PetMotion m=new PetMotion(1);m.sleeping=true;
        int total=0;
        for(int i=0;i<12;i++){
            var f=art.select(m,1000+total,1000,false,true);
            assertEquals("poke",art.visible);assertEquals(i,f.index());
            assertEquals(new Rect(i*192,0,(i+1)*192,208),f.src());
            assertEquals(96,f.anchorX());assertEquals(202,f.anchorY());
            assertEquals(expected[i],f.delay());
            Region r=art.outline(f,192,208);
            assertFalse(r.isEmpty());assertFalse(r.contains(0,0));assertFalse(r.contains(191,0));
            total+=expected[i];
            var last=art.select(m,999+total,1000,false,true);
            assertEquals(i,last.index());assertEquals(1,last.delay());
        }
        assertEquals(1530,total);
        assertEquals(0,art.select(m,2530,1000,false,true).index());assertEquals("idle",art.visible);
        art.select(m,4060,1000,false,true);assertEquals("idle",art.visible);
        assertEquals(0,art.select(m,4100,4100,false,true).index());assertEquals("poke",art.visible);
    }
    @Test public void tapDuringImpactPreservesBothAnimations()throws Exception{
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        PetMotion m=new PetMotion(1);m.sleeping=true;m.phase("land",300);
        long tap=art.pokeStart(m,750);assertEquals(1180,tap);
        assertEquals(7,art.select(m,1179,tap,false,true).index());assertEquals("land",art.visible);
        assertEquals(0,art.select(m,1180,tap,false,true).index());assertEquals("poke",art.visible);
        assertEquals(11,art.select(m,2709,tap,false,true).index());
        art.select(m,2710,tap,false,true);assertEquals("idle",art.visible);
    }
    private static void tap(DesktopPet p,int x,int y){
        long begin=SystemClock.uptimeMillis();
        event(p,begin,MotionEvent.ACTION_DOWN,x,y);waitMs(18);
        event(p,begin,MotionEvent.ACTION_UP,x,y);
    }
    @Test public void repeatedTapsRestartAndDragCancelsPendingPoke()throws Exception{
        Touch t=Robolectric.buildService(Touch.class).create().get();
        shadowOf(t.getSystemService(PowerManager.class)).setIsInteractive(true);
        Bridge.running=Bridge.paired=true;
        try{
            t.onServiceConnected();waitMs(60);
            JSONObject data=new JSONObject();DesktopPet.describe(data);
            DesktopPet p=ReflectionHelpers.getStaticField(DesktopPet.class,"instance");
            Canvas canvas=new Canvas(Bitmap.createBitmap(324,351,Bitmap.Config.ARGB_8888));
            int x=data.getInt("petX"),y=data.getInt("petY");
            int delay=ViewConfiguration.getDoubleTapTimeout();
            for(int i=1;i<=3;i++){
                tap(p,x,y);waitMs(delay+20);p.onDraw(canvas);DesktopPet.describe(data);
                assertEquals(i,data.getInt("petPokes"));assertEquals(0,data.getInt("petOpens"));
                assertEquals("poke",data.getString("petState"));assertEquals(0,data.getInt("petFrame"));
                waitMs(275);p.onDraw(canvas);DesktopPet.describe(data);
                assertEquals(3,data.getInt("petFrame"));
            }
            tap(p,x,y);waitMs(42);
            long t0=SystemClock.uptimeMillis();
            event(p,t0,MotionEvent.ACTION_DOWN,x,y);waitMs(12);
            event(p,t0,MotionEvent.ACTION_MOVE,x-125,y-350);waitMs(delay+50);
            p.onDraw(canvas);DesktopPet.describe(data);
            assertEquals("lift",data.getString("petState"));assertEquals(1,data.getInt("petDrags"));
            assertEquals(3,data.getInt("petPokes"));assertEquals(0,data.getInt("petOpens"));
            event(p,t0,MotionEvent.ACTION_UP,x-125,y-350);waitMs(2400);
            p.onDraw(canvas);DesktopPet.describe(data);
            assertEquals("idle",data.getString("petState"));assertEquals(y-350,data.getInt("petY"));
            assertEquals(0,data.getInt("petLandings"));assertEquals(3,data.getInt("petPokes"));
            JSONObject state=new JSONObject();PetJournal.describe(t,state);
            JSONObject counts=state.getJSONObject("petInbox").getJSONObject("totals");
            assertEquals(3,counts.getInt("poke"));assertEquals(1,counts.getInt("lift"));
            assertEquals(0,counts.getInt("throw"));assertEquals(0,counts.getInt("land"));
        }finally{Bridge.running=Bridge.paired=false;DesktopPet.sync();Touch.active=null;}
    }
    @Test public void allThirtyFramesKeepOriginalDurationsAnchorsAndAlpha()throws Exception{
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        String[] ids={"lift","toss","fall","land"};
        int[][] lengths={{80,70,80,80,70,80},{70,60,60,70,70,60,60,70},
            {60,60,70,60,60,60,70,60},{70,70,90,60,70,70,90,360}};
        int count=0;
        for(int i=0;i<ids.length;i++){
            PetArt.Clip clip=art.clips.get(ids[i]);int t=0;
            art.visible=ids[i];
            assertEquals(i!=3,clip.loop);
            for(int j=0;j<lengths[i].length;j++){
                var f=clip.at(t);
                assertEquals(j,f.index());assertEquals(96,f.anchorX());assertEquals(202,f.anchorY());
                assertEquals(lengths[i][j],f.delay());t+=f.delay();
                assertEquals(j,clip.at(t-1).index());
                Region r=art.outline(f,324,351);
                assertFalse(r.isEmpty());assertFalse(r.contains(0,0));assertFalse(r.contains(323,0));
                assertSame(r,art.outline(f,324,351));count++;
            }
            assertEquals(t,clip.length);assertEquals(i==3?7:0,clip.at(t).index());
        }
        assertEquals(30,count);
        assertEquals(1530,art.clips.get("poke").length);
    }
    @Test public void throwBothWaysAndSettleAtCommonRefreshRates()throws Exception{
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        for(int hz:new int[]{30,60,90,120})for(int dir:new int[]{-1,1}){
            PetMotion m=new PetMotion(3);m.limits(0,95,756,1880);
            m.grab(1);m.move(350,650);assertEquals("lift",m.phase);
            m.launch(dir*4900,-2300,2);assertEquals("toss",m.phase);
            boolean side=false,fall=false,land=false;
            for(int i=1;i<=hz*5;i++){
                long now=2+Math.round(i*1000f/hz);
                m.advance(1f/hz,now);art.select(m,now,0,false,true);
                assertTrue(m.x>=m.left&&m.x<=m.right&&m.y>=m.top&&m.y<=m.bottom);
                side|=m.vx*dir<0;fall|=art.visible.equals("fall");land|=art.visible.equals("land");
                if(m.landings>0&&now-m.since<880&&!m.phase.equals("idle"))assertEquals("land",art.visible);
            }
            assertTrue(side&&fall&&land);assertTrue(m.bounces>=2);
            assertEquals(1,m.landings);assertTrue(m.sleeping);
            assertEquals(m.bottom,m.y,0);assertEquals(0,m.vx,0);assertEquals("idle",art.visible);
        }
    }
    @Test public void gentleDropAndContactTiming()throws Exception{
        var art=new PetArt(RuntimeEnvironment.getApplication());
        PetMotion m=new PetMotion(1);m.limits(0,0,300,500);
        m.grab(1);m.move(20,499);m.launch(24,0,10);assertEquals("fall",m.phase);
        m.advance(.04f,50);assertTrue(m.sleeping);
        assertEquals(7,art.select(m,929,0,true,true).index());assertEquals("land",art.visible);
        art.select(m,930,0,true,true);assertEquals("work",art.visible);
        art.select(m,931,0,false,false);assertEquals("waiting",art.visible);
        var waiting=art.clips.get("waiting");assertEquals(2760,waiting.length);
        assertEquals(6,waiting.order.length);assertEquals(96,waiting.ax);assertEquals(202,waiting.ay);
        assertEquals(4,waiting.at(2130).index());assertEquals(0,waiting.at(2760).index());
        art.select(m,940,940,true,true);assertEquals("poke",art.visible);
        art.select(m,2470,940,false,true);assertEquals("idle",art.visible);
    }
    @Test public void contactMeshAndTouchFlags(){
        int cols=18,rows=16;float[] grid=new float[2*(cols+1)*(rows+1)];
        for(float p:new float[]{1,0,-.18f}){
            BellyPatch.mesh(grid,cols,rows,360,160,p);
            for(int y=0;y<=rows;y++)for(int x=0;x<=cols;x++){
                int i=2*(y*(cols+1)+x);
                if(x==0||x==cols||y==0||y==rows||p==0){
                    assertEquals(x*20,grid[i],.001f);assertEquals(y*10,grid[i+1],.001f);
                }
                if(y>0)assertTrue(grid[i+1]>grid[i+1-2*(cols+1)]);
                if(x>0)assertTrue(grid[i]>grid[i-2]);
            }
            float mid=grid[grid.length/2];assertEquals(80+.237f*p*160,mid,.001f);
        }
        int flag=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        assertNotEquals(0,DesktopPet.layout("effect",true).flags&flag);
        assertEquals(0,DesktopPet.layout("pet",false).flags&flag);
        assertNotEquals(0,DesktopPet.layout("pet",false).flags&WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
    }
    private static void event(DesktopPet p,long t,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,y,0);
        try{assertTrue(p.onTouchEvent(e));}finally{e.recycle();}
    }
    private static void waitMs(int ms){shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    @Test public void overlayTapsDragSwitchAndWake()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        Intent link=new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(DotLauncher.DOTS))
            .setPackage(DotLauncher.CHAT).addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo ri=new ResolveInfo();
        ri.activityInfo=new ActivityInfo();ri.activityInfo.packageName=DotLauncher.CHAT;
        ri.activityInfo.name=DotLauncher.CHAT+".Main";ri.activityInfo.exported=true;
        ri.activityInfo.applicationInfo=new ApplicationInfo();
        ri.activityInfo.applicationInfo.packageName=DotLauncher.CHAT;
        ri.activityInfo.applicationInfo.enabled=true;ri.activityInfo.enabled=true;ri.isDefault=true;
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(link,ri);
        Touch t=Robolectric.buildService(Touch.class).create().get();
        var power=shadowOf(t.getSystemService(PowerManager.class));power.setIsInteractive(true);
        Bridge.running=Bridge.paired=true;
        try{
            t.onServiceConnected();JSONObject data=new JSONObject();DesktopPet.describe(data);
            assertTrue(data.toString(),data.getBoolean("petVisible"));
            DesktopPet p=ReflectionHelpers.getStaticField(DesktopPet.class,"instance");
            waitMs(50);p.performClick();waitMs(410);DesktopPet.describe(data);
            assertEquals(1,data.getInt("petPokes"));
            tap(p,data.getInt("petX"),data.getInt("petY"));waitMs(65);
            tap(p,data.getInt("petX"),data.getInt("petY"));waitMs(410);DesktopPet.describe(data);
            assertEquals(1,data.getInt("petPokes"));assertEquals(1,data.getInt("petOpens"));
            JSONObject inbox=new JSONObject();PetJournal.describe(t,inbox);
            JSONObject report=inbox.getJSONObject("petInbox").getJSONArray("items").getJSONObject(0);
            assertEquals(1,report.getJSONObject("counts").getInt("poke"));
            assertEquals(0,report.getJSONObject("counts").getInt("throw"));
            assertEquals(1,report.getInt("ordinal"));assertEquals("app_link",report.getString("route"));
            Intent opened=shadowOf(app).getNextStartedActivity();assertNotNull(opened);
            assertEquals(DotLauncher.CHAT,opened.getPackage());assertEquals(DotLauncher.DOTS,opened.getDataString());
            assertNotEquals(0,opened.getFlags()&Intent.FLAG_ACTIVITY_NEW_TASK);
            var change=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            change.setPackageName("org.example.foreground");DesktopPet.changed(change);
            assertSame(p,ReflectionHelpers.getStaticField(DesktopPet.class,"instance"));
            long start=SystemClock.uptimeMillis();
            int x=data.getInt("petX"),y=data.getInt("petY");
            event(p,start,MotionEvent.ACTION_DOWN,x,y);waitMs(30);
            event(p,start,MotionEvent.ACTION_MOVE,x-230,y-450);waitMs(60);
            DesktopPet.describe(data);assertEquals(1,data.getInt("petDrags"));
            assertEquals(x-230,data.getInt("petX"));assertEquals(y-450,data.getInt("petY"));
            // Continue moving through UP to deliberately release into flight.
            event(p,start,MotionEvent.ACTION_UP,x-270,y-515);waitMs(2500);
            DesktopPet.describe(data);assertEquals(1,data.getInt("petLandings"));
            assertEquals(y,data.getInt("petY"));
            // Repeat actual double-taps, including one interval with no new actions.
            for(int i=0;i<2;i++){
                tap(p,data.getInt("petX"),data.getInt("petY"));waitMs(65);
                tap(p,data.getInt("petX"),data.getInt("petY"));waitMs(410);
                assertEquals(DotLauncher.DOTS,shadowOf(app).getNextStartedActivity().getDataString());
            }
            DesktopPet.describe(data);
            assertEquals(3,data.getInt("petOpens"));assertEquals(1,data.getInt("petPokes"));
            var reports=new JSONObject();
            PetJournal.get(t).execute(new JSONObject().put("op","petReports"),reports);
            var items=reports.getJSONArray("items");
            assertEquals(3,items.length());
            var flight=items.getJSONObject(1);
            assertEquals(report.getLong("eventId"),flight.getLong("after"));
            var counts=flight.getJSONObject("counts");
            assertEquals(0,counts.getInt("poke"));assertEquals(1,counts.getInt("lift"));
            assertEquals(1,counts.getInt("throw"));assertEquals(1,counts.getInt("land"));
            assertTrue(counts.getInt("rebound")>0);
            var empty=items.getJSONObject(2);
            assertEquals(flight.getLong("eventId"),empty.getLong("after"));
            assertNotEquals(empty.getString("key"),flight.getString("key"));
            for(String k:new String[]{"poke","lift","throw","land","rebound"})
                assertEquals(0,empty.getJSONObject("counts").getInt(k));
            power.setIsInteractive(false);DesktopPet.sync();DesktopPet.describe(data);
            assertFalse(data.getBoolean("petVisible"));
            power.setIsInteractive(true);DesktopPet.sync();DesktopPet.describe(data);
            assertTrue(data.getBoolean("petVisible"));
        }finally{Bridge.running=Bridge.paired=false;DesktopPet.sync();Touch.active=null;}
    }
}
