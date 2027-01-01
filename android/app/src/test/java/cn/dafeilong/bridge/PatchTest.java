package cn.dafeilong.bridge;

import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import java.time.Duration;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36,qualifiers="zh-rCN-w360dp-h799dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PatchTest {
    static final Rect AREA=new Rect(487,1874,781,2011);
    static final Rect FULL=new Rect(0,0,923,2048);
    static AccessibilityWindowInfo window(int id,int type,int layer,Rect rect){
        var w=AccessibilityWindowInfo.obtain();var h=shadowOf(w);
        h.setType(type);h.setDisplayId(0);h.setBoundsInScreen(rect);h.setLayer(layer);
        h.setActive(type==AccessibilityWindowInfo.TYPE_APPLICATION);h.setId(id);
        return w;
    }
    static AccessibilityWindowInfo app(int id){return window(id,AccessibilityWindowInfo.TYPE_APPLICATION,1,FULL);}
    @Test public void capturesActualKeyboardAndVisiblePortions(){
        var app=app(10);
        var ime=window(20,AccessibilityWindowInfo.TYPE_INPUT_METHOD,3,new Rect(0,1304,923,2048));
        var shade=window(21,AccessibilityWindowInfo.TYPE_SYSTEM,4,FULL);
        var other=app(11);
        assertTrue(FULL.contains(AREA)); // a bounds-only check accepted this in 0.2.6
        assertEquals(20,BellyPatch.exposed(List.of(app,ime),AREA).id());
        assertNull(BellyPatch.exposed(List.of(shade,app),AREA));
        assertEquals(10,BellyPatch.exposed(List.of(app,ime),new Rect(487,60,781,197)).id());
        var bar=window(23,AccessibilityWindowInfo.TYPE_SYSTEM,8,new Rect(0,1985,923,2048));
        assertEquals(new Rect(487,1874,781,1985),BellyPatch.exposed(List.of(app,bar),AREA).visible());
        var src=BellyPatch.exposed(List.of(app),AREA);assertEquals(10,src.id());
        assertNotEquals(src,BellyPatch.exposed(List.of(other),AREA));
        var split=window(22,AccessibilityWindowInfo.TYPE_APPLICATION,5,new Rect(500,0,923,2048));
        assertEquals(22,BellyPatch.exposed(List.of(split,app),AREA).id());
        var own=window(24,AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,7,AREA);
        shadowOf(own).setTitle("手机大肥龙");
        assertEquals(src,BellyPatch.exposed(List.of(app,own),AREA));
    }
    private static void waitMs(int ms){shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    private Touch t;
    private BellyPatch patch;
    private DesktopPet pet;
    private void start(){
        t=Robolectric.buildService(Touch.class).create().get();
        shadowOf(t.getSystemService(PowerManager.class)).setIsInteractive(true);
        Bridge.running=Bridge.paired=true;t.onServiceConnected();waitMs(240);
        pet=ReflectionHelpers.getStaticField(DesktopPet.class,"instance");
        patch=ReflectionHelpers.getField(pet,"patch");
        pet.removeCallbacks(ReflectionHelpers.getField(pet,"contact"));
        patch.layout(0,0,AREA.width(),AREA.height());
        shadowOf(t).setWindows(List.of(app(10)));
    }
    @After public void stop(){
        Bridge.running=Bridge.paired=false;DesktopPet.sync();Touch.active=null;
    }
    int ticket(){return ReflectionHelpers.getField(patch,"serial");}
    Bitmap data(){
        var b=Bitmap.createBitmap(AREA.width(),AREA.height(),Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.BLACK);Paint p=new Paint();p.setColor(Color.WHITE);
        new Canvas(b).drawRect(45,45,105,115,p);return b;
    }
    void deliver(int serial,Bitmap content,long age){
        patch.accept(serial,SystemClock.uptimeMillis()-age,AREA,new BellyPatch.Source(10,1,FULL),content);
    }
    void change(int type){
        var e=AccessibilityEvent.obtain(type);t.onAccessibilityEvent(e);
    }
    @Test public void scrollingTypingAndSwitchesInvalidateBothLiveAndLateTextures(){
        start();
        for(int type:new int[]{AccessibilityEvent.TYPE_WINDOWS_CHANGED,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_FOCUSED,AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED}){
            int serial=ticket();deliver(serial,data(),10);assertEquals("compressed",patch.state);
            for(int i=0;i<40;i++)change(type);
            assertNull(ReflectionHelpers.getField(patch,"pixels"));
            Bitmap late=data();deliver(serial,late,15);assertTrue(late.isRecycled());
            assertEquals("idle",patch.state);
        }
        Bitmap delayed=data();deliver(ticket(),delayed,700);assertFalse(delayed.isRecycled());
        assertEquals("compressed",patch.state);
    }
    @Test public void ownOverlayWindowEventsKeepThePressedTexture(){
        start();int serial=ticket();deliver(serial,data(),0);
        var own=window(24,AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,7,AREA);
        shadowOf(own).setTitle("手机大肥龙");
        shadowOf(t).setWindows(List.of(app(10),own));
        for(int i=0;i<40;i++){
            var e=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
            shadowOf((AccessibilityRecord)e).setWindowId(24);
            t.onAccessibilityEvent(e);
        }
        assertEquals("compressed",patch.state);
        assertEquals(serial,ticket());
        var e=AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
        shadowOf((AccessibilityRecord)e).setWindowId(10);
        t.onAccessibilityEvent(e);
        assertEquals("idle",patch.state);
    }
    @Test public void movementAndDetachRejectAnOutstandingCallback(){
        start();int serial=ticket();
        deliver(serial,data(),0);patch.lift();assertEquals("releasing",patch.state);
        Bitmap late=data();deliver(serial,late,20);assertTrue(late.isRecycled());
        change(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
        assertNull(ReflectionHelpers.getField(patch,"pixels"));
        serial=ticket();Bridge.running=false;DesktopPet.sync();
        late=data();deliver(serial,late,40);assertTrue(late.isRecycled());
        assertFalse(patch.isAttachedToWindow());
    }
    @Test public void keyboardClearsPaintedPixelsAndMeshFeathersAtEveryBorder()throws Exception{
        start();var old=data();deliver(ticket(),old,10);
        int w=AREA.width(),h=AREA.height();
        Bitmap pressed=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        ReflectionHelpers.setField(patch,"start",SystemClock.uptimeMillis()-210L);
        patch.onDraw(new Canvas(pressed));
        assertTrue(Color.alpha(pressed.getPixel(w/2,h/2))>210);
        for(int x:new int[]{0,w-1})for(int y:new int[]{0,h-1})assertTrue(Color.alpha(pressed.getPixel(x,y))<10);
        change(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
        var keyboard=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        keyboard.eraseColor(0xff35353a);
        Canvas c=new Canvas(keyboard);Paint paint=new Paint();paint.setColor(0xffb1b1b1);
        c.drawRoundRect(15,48,190,55,3,3,paint);
        Bitmap expected=keyboard.copy(Bitmap.Config.ARGB_8888,false);
        patch.onDraw(c);assertTrue(keyboard.sameAs(expected));
        // Recreate the old rectangular draw on synthetic keyboard pixels only.
        var before=expected.copy(Bitmap.Config.ARGB_8888,true);
        float[] grid=new float[2*(BellyPatch.COLS+1)*(BellyPatch.ROWS+1)];
        BellyPatch.mesh(grid,BellyPatch.COLS,BellyPatch.ROWS,w,h,1);
        new Canvas(before).drawBitmapMesh(old,BellyPatch.COLS,BellyPatch.ROWS,grid,0,null,0,new Paint());
        assertFalse(before.sameAs(expected));assertEquals(Color.BLACK,before.getPixel(5,5));
        String dir=System.getenv("PET_PREVIEW");
        if(dir!=null)for(var e:java.util.Map.of("legacy",before,"now",keyboard,"pressed",pressed).entrySet())
            try(var out=new java.io.FileOutputStream(new java.io.File(dir,"patch-"+e.getKey()+".png"))){
                assertTrue(e.getValue().compress(Bitmap.CompressFormat.PNG,100,out));
            }
    }
}
