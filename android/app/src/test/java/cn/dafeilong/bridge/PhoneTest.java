package cn.dafeilong.bridge;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import android.graphics.*;
import android.util.Base64;
import android.view.WindowManager;
import org.json.*;
import java.util.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class PhoneTest {
    @Test public void consentScreenStartsOfflineAndPrivate(){
        try(var a=Robolectric.buildActivity(MainActivity.class).setup()){
            assertNull(Shadows.shadowOf(a.get()).getNextStartedActivity());
            assertFalse(Bridge.running);
            assertFalse(Binding.active(a.get()));
        }
    }
    @Implements(android.os.Environment.class)
    public static class TestStorage extends org.robolectric.shadows.ShadowEnvironment {
        static boolean available;
        @Implementation public static boolean isExternalStorageManager(){return available;}
    }
    @Test @Config(shadows=TestStorage.class) public void noFallbackFromDeniedSharedStorage()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        TestStorage.available=false;
        var request=new JSONObject().put("action","list").put("storage","shared");
        assertEquals("ALL_FILES_PERMISSION_REQUIRED",assertThrows(Touch.Refusal.class,
            ()->SharedFiles.execute(app,request,new JSONObject())).getMessage());
        TestStorage.available=true;
        try{
            var data=new JSONObject();
            SharedFiles.execute(app,request.put("path","Dot-fixture.txt").put("action","write").put("text","中文测试"),data);
            assertEquals("shared",data.getString("storage"));
            SharedFiles.execute(app,request.put("action","read"),data);
            assertEquals("中文测试",data.getString("text"));
            SharedFiles.execute(app,request.put("action","delete"),data);
            assertThrows(Touch.Refusal.class,()->SharedFiles.execute(app,request.put("path","../private"),data));
        }finally{TestStorage.available=false;}
    }
    @Test public void dotTabLabelIsExact(){
        assertTrue(DotLauncher.tabLabel("Dot"));
        assertFalse(DotLauncher.tabLabel("Dot test"));
        assertFalse(DotLauncher.tabLabel("输入 Dot"));
    }
    @Test public void dragonUsesRealConnectionState(){
        assertEquals(DragonView.State.IDLE,DragonView.stateFor(false,false,true,false));
        assertEquals(DragonView.State.CONNECTING,DragonView.stateFor(false,true,true,false));
        assertEquals(DragonView.State.CONNECTING,DragonView.stateFor(true,false,true,false));
        assertEquals(DragonView.State.CONNECTING,DragonView.stateFor(true,false,false,true));
        assertEquals(DragonView.State.WORKING,DragonView.stateFor(true,false,true,true));
        assertEquals(DragonView.State.IDLE,DragonView.stateFor(false,false,true,false));
    }
    @Test public void fullRangeMappingInAllRotations(){
        for(int r=0;r<4;r++){
            var g=Geometry.of(r%2==0?1080:2396,r%2==0?2396:1080,r);
            assertEquals(r%2==0?1080:2396,g.w());
            assertEquals(0,g.x(0));assertEquals(g.width()-1,g.x(g.w()-1));
            assertEquals(0,g.y(0));assertEquals(g.height()-1,g.y(g.h()-1));
            for(int i=1;i<g.w();i++)assertTrue(g.x(i)>g.x(i-1));
            assertThrows(IllegalArgumentException.class,()->g.x(g.w()));
            assertThrows(IllegalArgumentException.class,()->g.y(-1));
        }
    }
    @Test public void allAppsIncludeSystemAndManualScopeClipsToWindow()throws Exception{
        assertTrue(AppScope.eligible("com.android.settings"));
        assertTrue(AppScope.eligible("com.android.systemui"));
        assertTrue(AppScope.eligible("com.miui.securitycenter"));
        assertTrue(AppScope.eligible("cn.dafeilong.bridge"));
        assertTrue(AppScope.eligible("cn.dafeilong.practice"));
        var g=Geometry.of(500,800,0);
        var page=new Touch.Page("demo",1,new Rect(0,80,500,800),List.of(new Rect(0,550,500,800)),new JSONArray(),g);
        page.check(20,100);
        assertThrows(Touch.Refusal.class,()->page.check(24,32));
        assertThrows(Touch.Refusal.class,()->page.check(130,650));
        assertFalse(page.same(new Touch.Page("demo",1,page.bounds(),List.of(),new JSONArray(),Geometry.of(500,800,2))));
    }
    @Test public void enrollmentUsesPublicDigestOnly(){
        String k="a".repeat(64);
        assertEquals("DF1-ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb",Vault.fingerprint(k));
        assertNotEquals(Vault.fingerprint(k),Vault.fingerprint(Vault.random(32)));
        assertThrows(IllegalArgumentException.class,()->Vault.fingerprint("invalid"));
    }
    @Test public void rejectAmbiguousOrigins(){
        assertEquals("https://relay.example",Vault.origin("https://relay.example/"));
        for(String bad:List.of("https://a.example@b.example","https://a.example:99","https://a.example?x","https://a.example/foo","http://a.example"))
            assertThrows(IllegalArgumentException.class,()->Vault.origin(bad));
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void jpegMasksImeAndEdges()throws Exception{
        Bitmap b=Bitmap.createBitmap(400,800,Bitmap.Config.ARGB_8888);b.eraseColor(Color.WHITE);
        var page=new Touch.Page("demo",1,new Rect(0,50,400,800),List.of(new Rect(0,500,400,800)),new JSONArray(),Geometry.of(400,800,0));
        byte[] data=Base64.decode(Projection.encode(b,page),Base64.NO_WRAP);
        var read=BitmapFactory.decodeByteArray(data,0,data.length);
        assertEquals(400,read.getWidth());assertEquals(800,read.getHeight());
        assertTrue(Color.red(read.getPixel(50,25))<10);
        assertTrue(Color.red(read.getPixel(50,250))>240);
        assertTrue(Color.red(read.getPixel(50,725))<10);
    }
    @Test public void fileTransferAndRangeRead()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var q=new JSONObject().put("local",true).put("path","bridge-test");
        SharedFiles.execute(app,q.put("action","mkdir"),new JSONObject());
        q.put("path","bridge-test/example.txt").put("action","write").put("text","first");
        SharedFiles.execute(app,q,new JSONObject());
        SharedFiles.execute(app,q.put("text","追加").put("append",true),new JSONObject());
        var full=new JSONObject();
        SharedFiles.execute(app,q.put("action","read"),full);
        assertEquals("first追加",full.getString("text"));
        var part=new JSONObject();
        SharedFiles.execute(app,q.put("offset",5).put("length",3).put("binary",true),part);
        assertEquals("追",new String(Base64.decode(part.getString("base64"),Base64.DEFAULT),java.nio.charset.StandardCharsets.UTF_8));
        SharedFiles.execute(app,q.put("action","delete"),new JSONObject());
        SharedFiles.execute(app,q.put("path","bridge-test"),new JSONObject());
        q.put("path","../shared_prefs");
        assertThrows(Touch.Refusal.class,()->SharedFiles.execute(app,q,new JSONObject()));
    }
    @Test public void chosenWindowLetterboxingUsesPhysicalTouchBounds(){
        var g=Geometry.of(1080,2400,0);
        var bottom=new Rect(0,1200,1080,2400);
        assertTrue(Projection.matchesWindow(bottom,g,1080,1200));
        assertFalse(Projection.matchesWindow(bottom,g,1080,2400));
        assertEquals(new Rect(0,600,1080,1800),Projection.capturedRect(g,1080,1200));
        assertEquals(new Rect(240,0,840,2400),Projection.capturedRect(g,300,1200));
    }
}
