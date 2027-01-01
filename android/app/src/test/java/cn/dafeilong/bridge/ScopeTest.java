package cn.dafeilong.bridge;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import java.io.*;
import org.robolectric.annotation.GraphicsMode;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,31,32,33,34,35,36})
public class ScopeTest {
    private final Application app=RuntimeEnvironment.getApplication();
    private static final String A="cn.dafeilong.practice", B="org.example.snowbank", C="org.example.newapp";
    private void install(String pkg){
        Intent intent=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        var pm=shadowOf(app.getPackageManager());
        PackageInfo pi=new PackageInfo();pi.packageName=pkg;
        pi.applicationInfo=new ApplicationInfo();pi.applicationInfo.packageName=pkg;
        pi.applicationInfo.enabled=true;
        var a=new ActivityInfo();a.packageName=pkg;a.applicationInfo=pi.applicationInfo;
        a.name=pkg+".Main";a.exported=true;a.enabled=true;
        pi.activities=new ActivityInfo[]{a};pm.installPackage(pi);
        ResolveInfo ri=new ResolveInfo();ri.activityInfo=a;ri.nonLocalizedLabel=pkg.equals(A)?"大肥龙验收板":pkg.equals(B)?"雪景相册":pkg;
        pm.addResolveInfoForIntent(intent,ri);
    }
    @Before public void prepare(){
        install(A);install(B);
        AppScope.save(app,Set.of());
    }
    @After public void reset(){Bridge.running=false;}
    private TextView find(View view,String label){
        if(view instanceof TextView v && v.getText().toString().equals(label))return v;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            TextView match=find(group.getChildAt(i),label);
            if(match!=null)return match;
        }
        return null;
    }
    private TextView control(Activity a,String text){
        var v=find(a.getWindow().getDecorView(),text);
        assertNotNull("Missing "+text,v);assertTrue(v.isEnabled());return v;
    }
    @Test public void temporaryUnbindPausesAndRealDisableStops(){
        String setting=android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
        String service=new ComponentName(app,Touch.class).flattenToShortString();
        android.provider.Settings.Secure.putString(app.getContentResolver(),setting,service);
        Bridge.running=true;
        var first=Robolectric.buildService(Touch.class).create();
        first.get().onServiceConnected();
        first.destroy();
        assertNull(Touch.active);
        assertNull(shadowOf(app).getNextStoppedService());
        var next=Robolectric.buildService(Touch.class).create();
        next.get().onServiceConnected();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
        assertNull(shadowOf(app).getNextStoppedService());
        assertSame(next.get(),Touch.active);
        next.destroy();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
        assertNull(shadowOf(app).getNextStoppedService());
        assertTrue(Bridge.running);
        var last=Robolectric.buildService(Touch.class).create();
        last.get().onServiceConnected();
        android.provider.Settings.Secure.putString(app.getContentResolver(),setting,"");
        last.destroy();
        assertNull(Touch.active);
        assertTrue(Touch.disabled(app));
    }
    @Test public void settingsIsSelectableWithAndWithoutLauncherIcon()throws Exception{
        String pkg="com.android.settings";
        var pm=app.getPackageManager();
        PackageInfo pi=new PackageInfo();pi.packageName=pkg;
        pi.applicationInfo=new ApplicationInfo();pi.applicationInfo.packageName=pkg;
        pi.applicationInfo.flags=ApplicationInfo.FLAG_SYSTEM;pi.applicationInfo.enabled=true;
        ActivityInfo a=new ActivityInfo();a.name=pkg+".Main";a.packageName=pkg;a.applicationInfo=pi.applicationInfo;
        a.enabled=true;a.exported=true;pi.activities=new ActivityInfo[]{a};
        shadowOf(pm).installPackage(pi);
        ResolveInfo ri=new ResolveInfo();ri.activityInfo=a;ri.nonLocalizedLabel="设置";ri.isDefault=true;
        for(String action:List.of(android.provider.Settings.ACTION_SETTINGS,android.provider.Settings.ACTION_WIFI_SETTINGS)){
            shadowOf(pm).addResolveInfoForIntent(new Intent(action),ri);
            shadowOf(pm).addResolveInfoForIntent(new Intent(action).setPackage(pkg),ri);
        }
        AppScope.save(app,Set.of(),true);
        assertTrue(AppScope.read(app).containsAll(Set.of(A,B,pkg,BuildConfig.APPLICATION_ID)));
        assertEquals(pkg,AppScope.launchIntent(pm,pkg,"",AppScope.read(app)).getComponent().getPackageName());
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS,
            AppScope.launchIntent(pm,pkg,"wifi",AppScope.read(app)).getAction());
    }
    private void enrolled(){
        app.getSharedPreferences("device",0).edit().putString("value","fixture").apply();
        app.getSharedPreferences("setup",0).edit().putBoolean("files",true).putBoolean("notifications",true).apply();
        Touch.active=Robolectric.buildService(Touch.class).create().get();
    }
    @Test public void firstConsentFollowsFutureInstalls(){
        enrolled();
        try(var first=Robolectric.buildActivity(MainActivity.class).setup()){
            assertNull(find(first.get().getWindow().getDecorView(),"选择应用"));
            control(first.get(),"开启全部应用协助并进入 Dot").performClick();
            assertTrue(AppScope.all(app));
            assertEquals(Bridge.ASSIST,shadowOf(app).getNextStartedService().getAction());
            install(C);
            assertTrue(AppScope.read(app).containsAll(Set.of(A,B,C,BuildConfig.APPLICATION_ID)));
        }finally{Touch.active=null;}
    }
    @Test public void activeSessionJumpsToChatWithoutHomeOrServiceRestart(){
        enrolled();
        Bridge.running=true;
        AppScope.save(app,Set.of(),true);
        Intent link=new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(DotLauncher.DOTS))
            .setPackage(DotLauncher.CHAT).addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo ri=new ResolveInfo();
        ri.activityInfo=new ActivityInfo();ri.activityInfo.packageName=DotLauncher.CHAT;
        ri.activityInfo.name=DotLauncher.CHAT+".Main";ri.activityInfo.exported=true;
        ri.activityInfo.applicationInfo=new ApplicationInfo();
        ri.activityInfo.applicationInfo.packageName=DotLauncher.CHAT;
        ri.activityInfo.applicationInfo.enabled=true;ri.activityInfo.enabled=true;ri.isDefault=true;
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(link,ri);
        try(var a=Robolectric.buildActivity(MainActivity.class).setup()){
            var target=shadowOf(a.get()).getNextStartedActivity();
            assertNotNull(target);
            assertEquals(DotLauncher.CHAT,target.getPackage());
            assertEquals(DotLauncher.DOTS,target.getDataString());
            assertTrue(a.get().isFinishing());
            assertNull(shadowOf(app).getNextStartedService());
            assertTrue(Bridge.running);
        }finally{Touch.active=null;}
    }
    @Test public void managementShortcutNeverRedirects(){
        enrolled();Bridge.running=true;
        AppScope.save(app,Set.of(),true);
        var intent=new Intent(app,MainActivity.class).setAction(Intent.ACTION_APPLICATION_PREFERENCES);
        try(var a=Robolectric.buildActivity(MainActivity.class,intent).setup()){
            assertNull(shadowOf(a.get()).getNextStartedActivity());
            assertNotNull(control(a.get(),"停止远程协助"));
            assertNotNull(control(a.get(),"连接设置"));
            assertNull(find(a.get().getWindow().getDecorView(),"取消全选"));
            assertFalse(a.get().isFinishing());
        }finally{Touch.active=null;}
    }
    private void fallback(View v,Typeface font){
        if(v instanceof TextView t && !t.getPaint().hasGlyph("龙"))
            t.setTypeface(font,t.getTypeface()==null?Typeface.NORMAL:t.getTypeface().getStyle());
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)fallback(g.getChildAt(i),font);
    }
    private void render(View v,String name,int w,int h)throws IOException{
        String dir=System.getenv("SCOPE_SHOTS");
        File font=new File("C:/Windows/Fonts/msyh.ttc");
        if(!font.isFile())font=new File("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc");
        if(font.isFile())fallback(v,Typeface.createFromFile(font));
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        v.layout(0,0,w,h);
        Bitmap bmp=Bitmap.createBitmap(w/2,h/2,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bmp);canvas.scale(.5f,.5f);
        v.draw(canvas);
        if(dir!=null)try(var out=new FileOutputStream(new File(dir,name+".png"))){
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG,100,out));
        }
        bmp.recycle();
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk=36,qualifiers="zh-rCN-w360dp-h799dp-xxhdpi")
    public void renderSessionControls()throws Exception{
        String original=Bridge.status;
        enrolled();
        try(var first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=first.get().findViewById(android.R.id.content);
            render(root,"first-use",1080,2396);
            assertNull(find(root,"复制配对码"));
            assertNull(find(root,"选择应用"));
        }
        AppScope.save(app,Set.of(),true);
        Bridge.running=true;Bridge.paired=true;Bridge.status="云端已绑定 · 连接正常";
        var intent=new Intent(app,MainActivity.class).setAction(Intent.ACTION_APPLICATION_PREFERENCES);
        try(var a=Robolectric.buildActivity(MainActivity.class,intent).setup()){
            View root=a.get().findViewById(android.R.id.content);
            render(root,"manage",1080,2396);
            assertTrue(control(a.get(),Bridge.status).isShown());
            assertTrue(control(a.get(),"停止远程协助").isShown());
            assertTrue(control(a.get(),"进入 Dot").isShown());
            assertNull(find(root,"选择应用"));
        }finally{Bridge.status=original;Bridge.paired=false;Touch.active=null;}
    }
    private Touch.Page page(String button,String unrelated,int window)throws Exception{
        JSONArray nodes=new JSONArray();
        nodes.put(new JSONObject().put("text",button).put("bounds",new JSONArray("[25,25,125,85]")));
        nodes.put(new JSONObject().put("text",unrelated).put("bounds",new JSONArray("[25,250,125,350]")));
        return new Touch.Page(A,window,new Rect(0,0,500,800),List.of(),nodes,Geometry.of(500,800,0));
    }
    @Test public void launchAndKeyboardTransitionsDiscardOnlyUnstablePictures()throws Exception{
        var full=page("输入","10:00",1);
        var opening=new Touch.Page(A,1,new Rect(320,0,500,800),List.of(),full.nodes(),full.geo());
        var keyboard=new Touch.Page(A,1,full.bounds(),List.of(new Rect(0,470,500,800)),full.nodes(),full.geo());
        var pages=new ArrayDeque<>(List.of(opening,opening, opening,full, full,full,full));
        List<Touch.Page> captured=new ArrayList<>();
        Bridge.TakeImage take=p->{captured.add(p);return "image-"+captured.size();};
        var launch=Bridge.readBack("launch",A,()->true,pages::remove,take,ms->{});
        assertEquals("image-1",launch.jpeg());
        assertEquals(List.of(full),captured);
        pages.addAll(List.of(full,full,keyboard, keyboard,keyboard,keyboard));
        var focused=Bridge.readBack("tap","",()->true,pages::remove,take,ms->{});
        assertEquals("image-3",focused.jpeg());
        assertEquals(keyboard,focused.page());
        pages.addAll(List.of(keyboard,full, full,full,full));
        assertEquals(full,Bridge.readBack("tap","",()->true,pages::remove,take,ms->{}).page());
        var denied=assertThrows(Touch.Refusal.class,()->Bridge.readBack("tap","",()->true,
            ()->{throw new Touch.Refusal("OUTSIDE_SCOPE");},take,ms->fail("retry outside scope")));
        assertEquals("OUTSIDE_SCOPE",denied.getMessage());
    }
    @Test public void geometryAndOverlayChangesInvalidateBatchCursors()throws Exception{
        var before=page("确认","12:00",1);
        assertTrue(before.sameSurface(page("确认","12:01",1)));
        assertFalse(before.sameSurface(page("确认","12:00",2)));
        assertFalse(Touch.coversDisplay(new Rect(0,0,25,800),before.geo()));
        assertTrue(Touch.coversDisplay(new Rect(0,0,500,800),before.geo()));
    }
    @Test public void imageFailureStillReturnsControlsAndNeverRepeatsTheAction()throws Exception{
        var p=page("确认","内容",1);
        var result=Bridge.readBack("tap","",()->true,()->p,
            scene->{throw new Touch.Refusal("FRAME_TIMEOUT");},ms->{});
        assertNull(result.jpeg());
        assertEquals("FRAME_TIMEOUT",result.imageError());
        assertEquals("确认",result.page().nodes().getJSONObject(0).getString("text"));
    }
    @Test public void mixedFormMasksJustPasswordAndKeepsTheNormalButton()throws Exception{
        var g=Geometry.of(500,800,0);
        var secret=new android.view.accessibility.AccessibilityNodeInfo();
        secret.setVisibleToUser(true);secret.setEditable(true);secret.setPassword(true);secret.setText("fixture-only");
        secret.setBoundsInScreen(new Rect(5,10,430,72));
        var ordinary=new android.view.accessibility.AccessibilityNodeInfo();
        ordinary.setVisibleToUser(true);ordinary.setClickable(true);ordinary.setText("下一步");
        ordinary.setBoundsInScreen(new Rect(20,150,330,220));
        var view=new Touch.Viewport(secret,g,new Rect(0,0,500,800));
        view.advance();view.add(ordinary);
        assertEquals(1,view.mask.size());assertFalse(view.nodes.toString().contains("fixture-only"));
        assertTrue(view.nodes.getJSONObject(0).getBoolean("password"));
        assertEquals("下一步",view.nodes.getJSONObject(1).getString("text"));
    }
}
