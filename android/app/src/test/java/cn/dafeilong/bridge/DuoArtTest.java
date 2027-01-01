package cn.dafeilong.bridge;

import android.graphics.*;
import android.os.Looper;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DuoArtTest {
    @Test public void approvedFramesUseRealTouchAndGripAnchors()throws Exception{
        DuoArt a=new DuoArt(RuntimeEnvironment.getApplication());
        assertEquals(700,a.clip("tap").length());
        assertFalse(a.clip("tap").at(319).touching());
        assertTrue(a.clip("tap").at(320).touching());
        assertTrue(a.clip("tap").at(499).touching());
        assertFalse(a.clip("tap").at(500).touching());
        for(String action:new String[]{"tap","slide"}){
            for(DuoArt.Pose p:a.clip(action).poses()){
                if(p.touching()){
                    assertEquals(0,p.sx()+p.px(),0.001f);
                    assertEquals(0,p.sy()+p.py(),0.001f);
                }
                if(p.attached()){
                    assertEquals(p.sx()+p.tx(),p.bx()+p.gx(),0.001f);
                    assertEquals(p.sy()+p.ty(),p.by()+p.gy(),0.001f);
                }
            }
        }
        for(boolean mirror:new boolean[]{false,true}){
            DuoArt.Pose p=a.clip("grab").at(0);
            float anchor=DuoArt.anchorX(187,p,1.4f,mirror);
            assertEquals(187,DuoArt.originX(anchor,p,1.4f,mirror),0.01f);
            assertEquals(262,DuoArt.originY(DuoArt.anchorY(262,p,1.4f),p,1.4f),0.01f);
            Bitmap bmp=Bitmap.createBitmap(700,700,Bitmap.Config.ARGB_8888);
            a.draw(new Canvas(bmp),a.clip("tap").at(320),350,350,1,mirror);
            int[] data=new int[700*700];bmp.getPixels(data,0,700,0,0,700,700);
            int colored=0;for(int px:data)if(Color.alpha(px)>0)colored++;
            assertTrue(colored>10000);bmp.recycle();
        }
    }
    @Test public void nextApproachStartsAtLastSuccessfulGestureEnd(){
        DuoOverlay.remember(121,278,1080,2400);
        shadowOf(Looper.getMainLooper()).idle();
        PointF p=DuoOverlay.startPoint(42,64,1080,2400);
        assertEquals(121,p.x,0);assertEquals(278,p.y,0);
        DuoOverlay.remember(934,1803,1080,2400);
        shadowOf(Looper.getMainLooper()).idle();
        p=DuoOverlay.startPoint(42,64,1080,2400);
        assertEquals(934,p.x,0);assertEquals(1803,p.y,0);
        p=DuoOverlay.startPoint(42,64,2400,1080);
        assertEquals(42,p.x,0);assertEquals(64,p.y,0);
    }
    @Test public void chainTravelIsContinuousAndFasterThanRegrabbing(){
        assertEquals(0,DuoOverlay.chainTravel(100,200,100,200,1.5f));
        assertTrue(DuoOverlay.chainTravel(100,200,200,200,1.5f)<DuoOverlay.travel(100,200,200,200,1.5f));
        assertTrue(DuoOverlay.chainTravel(0,0,1080,2400,1.5f)<=320);
        assertTrue(DuoOverlay.chainTravel(0,0,500,500,1.5f)>
            DuoOverlay.chainTravel(0,0,100,100,1.5f));
    }

}
