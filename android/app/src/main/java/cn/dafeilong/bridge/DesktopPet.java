package cn.dafeilong.bridge;

import android.app.KeyguardManager;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;
import java.io.IOException;
import java.util.concurrent.*;
import org.json.*;

final class DesktopPet extends View {
    private final Touch service;
    private final WindowManager wm;
    private final WindowManager.LayoutParams bounds=layout("手机大肥龙",false);
    private final PetArt art;
    // PetArt retains only atlas data and draw state, never a View or a Context.
    private static java.lang.ref.WeakReference<PetArt> lastArt=new java.lang.ref.WeakReference<>(null);
    private final PetMotion body;
    private final BellyPatch patch;
    // Android may deliver a screenshot after the window was removed. Keep
    // one serial callback executor, drain/release late hardware buffers, then
    // allow its idle thread to exit. It retains no service between requests.
    private static final Executor sampler=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,
        new LinkedBlockingQueue<>());
    private final int slop;
    private final float density;
    private int sw,sh;
    private boolean attached,dragging,pressed,moving,duoHidden,aiDrop;
    private float dx,dy,startX,startY;
    private long lastFrame,pokeAt,firstTap;
    private long downAt;
    private int finger;
    private static volatile long busyUntil;
    private static volatile DesktopPet instance;
    private static volatile String failure;
    private volatile int drags,pokes,opens;
    private volatile String state="idle";
    private volatile int cx,cy,index,shown;
    private Region lastOutline;
    private final Runnable single=this::startPoke;
    private void startPoke(){
        firstTap=0;
        if(attached){pokeAt=art.pokeStart(body,SystemClock.uptimeMillis());pokes++;PetJournal.record(service,"poke");invalidate();}
    }
    private final Runnable contact=this::restOnSurface,animate=this::step,redraw=this::invalidate;
    static WindowManager.LayoutParams layout(String name,boolean passThrough){
        var p=new WindowManager.LayoutParams(1,1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED|
            (passThrough?WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE:0),PixelFormat.TRANSLUCENT);
        p.setTitle(name);p.gravity=Gravity.TOP|Gravity.LEFT;p.setFitInsetsTypes(0);
        p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.windowAnimations=0;
        return p;
    }
    static boolean awake(Context c){
        var guard=c.getSystemService(KeyguardManager.class);
        return c.getSystemService(PowerManager.class).isInteractive()&&!guard.isKeyguardLocked()&&!guard.isDeviceLocked();
    }
    // All paths converge on the main looper. A service-owned callback survives
    // loss of the overlay (a callback posted on the missing View would not).
    private static final Handler monitor=new Handler(Looper.getMainLooper());
    private static final Runnable check=DesktopPet::sync;
    private static long due,retryAfter,lastSignal;
    private static int misses,waits;
    private static volatile int created;
    private static volatile String windowState="stopped",lastIssue;
    private static volatile long checkedAt;
    private volatile boolean lost;
    private volatile boolean windowAttached,windowVisible;
    private long added;
    private static void schedule(long delay){
        if(Touch.active==null||!Bridge.running)return;
        long target=SystemClock.uptimeMillis()+delay;
        if(due!=0&&due<=target&&monitor.hasCallbacks(check))return;
        monitor.removeCallbacks(check);due=target;monitor.postAtTime(check,due);
    }
    private static void retire(){
        DesktopPet old=instance;instance=null;
        if(old!=null)old.close();
    }
    private static void retry(String reason){
        long delay=Math.min(30000,350L<<Math.min(7,misses++));
        failure=lastIssue=reason;
        windowState="retry";
        retryAfter=SystemClock.uptimeMillis()+delay;
        android.util.Log.w("DafeilongBridge","Overlay "+reason+" retryMs="+delay);
        schedule(delay);
    }
    static void screen(boolean off){
        waits=0;
        if(off){
            // Guard against a SCREEN_OFF sent before PowerManager settles.
            retire();windowState="screen_off";schedule(900);
        }else sync();
    }
    static void sync(){
        monitor.removeCallbacks(check);due=0;
        DotBubble.sync();
        Touch service=Touch.active;
        if(service==null||!Bridge.running){
            retire();windowState="stopped";waits=misses=0;retryAfter=lastSignal=0;
            return;
        }
        if(instance!=null&&instance.service!=service){retire();retryAfter=0;misses=0;}
        checkedAt=System.currentTimeMillis();
        long now=SystemClock.uptimeMillis();
        if(!awake(service)){
            retire();
            boolean interactive=service.getSystemService(PowerManager.class).isInteractive();
            windowState=interactive?"locked":"screen_off";
            // Uptime callbacks do not wake a sleeping phone. No USER_PRESENT
            // broadcast or separate accessibility event is required to recover.
            schedule(interactive?Math.min(4000,200L<<Math.min(5,waits++)):5000);
            return;
        }
        waits=0;
        DesktopPet existing=instance;
        if(existing!=null){
            if(!existing.lost&&existing.bound()){
                existing.windowVisible=existing.isShown()&&existing.getWindowVisibility()==VISIBLE;
                windowState=existing.windowVisible?"shown":"attached";
                if(now-existing.added>=5000)misses=0;
                schedule(10000);
                return;
            }
            // addView can succeed before the first traversal attaches the view.
            if(!existing.lost&&now-existing.added<750){schedule(180);return;}
            if(now-existing.added>=5000)misses=0;
            retire();retry(existing.lost?existing.loss:"unattached");return;
        }
        if(now<retryAfter){schedule(retryAfter-now);return;}
        DesktopPet pet=null;
        try{
            pet=new DesktopPet(service);pet.attach();instance=pet;failure=null;
            pet.added=now;created++;windowState="attaching";
            android.util.Log.i("DafeilongBridge","Overlay added #"+created);
            schedule(180);
        }catch(RuntimeException|IOException e){
            if(pet!=null)pet.close();
            retry(e.getClass().getSimpleName());
        }
    }
    private boolean bound(){
        return attached&&getParent()!=null&&isAttachedToWindow()&&getWindowToken()!=null
            &&patch.getParent()!=null&&patch.isAttachedToWindow()&&patch.getWindowToken()!=null;
    }
    private String loss;
    static void missing(View view,String cause){
        DesktopPet p=instance;
        if(p==null||p.lost||view!=p&&view!=p.patch)return;
        p.lost=true;p.loss=cause;p.windowVisible=p.windowAttached=false;
        windowState="lost";schedule(40);
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();windowAttached=true;
    }
    @Override protected void onDetachedFromWindow(){
        windowAttached=windowVisible=false;
        missing(this,"pet_detached");super.onDetachedFromWindow();
    }
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        windowVisible=windowAttached&&visibility==VISIBLE;
        if(instance==this){
            if(visibility!=VISIBLE){patch.clear();removeCallbacks(contact);}
            else sceneChanged(patch);
            schedule(120);
        }
    }
    static void windowSignal(){
        // Coalesce event bursts. Do not keep pushing a pending check into the future.
        if(!Bridge.running||Touch.active==null)return;
        long now=SystemClock.uptimeMillis();
        if(now>=lastSignal&&now-lastSignal<350&&lastSignal!=0){
            schedule(350-(now-lastSignal));return;
        }
        lastSignal=now;schedule(80);
    }
    static void changed(AccessibilityEvent event){
        DesktopPet p=instance;
        int type=event.getEventType();
        if(p==null||type==AccessibilityEvent.TYPE_WINDOWS_CHANGED||type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            windowSignal();
        if(p==null||p.lost)return;
        // Animated touch regions and moving contact patches produce window
        // events of their own. They never change the captured application.
        if(type==AccessibilityEvent.TYPE_WINDOWS_CHANGED&&event.getWindowId()>=0){
            for(var window:p.service.getWindows()){
                if(window.getId()==event.getWindowId()&&BellyPatch.ownOverlay(window))return;
            }
        }
        if(type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED&&
            p.service.getPackageName().contentEquals(String.valueOf(event.getPackageName())))return;
        if((type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED||type==AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED||
            type==AccessibilityEvent.TYPE_VIEW_FOCUSED||type==AccessibilityEvent.TYPE_VIEW_SCROLLED)&&!p.patch.affected(event))return;
        if(type==AccessibilityEvent.TYPE_WINDOWS_CHANGED||type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED||
                type==AccessibilityEvent.TYPE_VIEW_SCROLLED||type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED||
                type==AccessibilityEvent.TYPE_VIEW_FOCUSED||type==AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
            sceneChanged(p.patch);
    }
    static void sceneChanged(BellyPatch layer){
        DesktopPet p=instance;
        if(p==null||p.patch!=layer||p.lost)return;
        p.patch.clear();
        // Coalesce an event burst without postponing an already scheduled
        // contact capture indefinitely.
        if(p.body.sleeping||p.dragging){
            if(p.getHandler()!=null&&!p.getHandler().hasCallbacks(p.contact))
                p.postDelayed(p.contact,500);
        }else p.removeCallbacks(p.contact);
    }
    static void work(){
        busyUntil=SystemClock.uptimeMillis()+1600;
        DesktopPet p=instance;if(p!=null)p.postInvalidate();
    }
    static DesktopPet forDuo(Touch s){
        DesktopPet p=instance;
        return p!=null&&p.service==s&&p.duoAvailable()&&!p.pressed?p:null;
    }
    static boolean attentionHaptic()throws Exception{
        var result=new java.util.concurrent.CompletableFuture<Boolean>();
        monitor.post(()->{
            DesktopPet pet=instance;
            try{result.complete(pet!=null&&pet.windowVisible&&!pet.lost&&awake(pet.service)&&
                pet.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM));}
            catch(RuntimeException e){result.complete(false);}
        });
        return result.get(3,java.util.concurrent.TimeUnit.SECONDS);
    }
    static int[] bubbleAnchor(){DesktopPet p=instance;return p==null?null:p.duoBounds();}
    static boolean mayAnimate(Touch s){
        DesktopPet p=instance;
        return p!=null&&p.service==s&&p.windowVisible&&!p.lost;
    }
    boolean duoAvailable(){return instance==this&&attached&&!lost&&awake(service)&&Bridge.running&&!pressed;}
    int[] duoBounds(){return new int[]{bounds.x,bounds.y,bounds.width,bounds.height,sw,sh};}
    void duoHide(){
        if(duoHidden)return;
        duoHidden=true;
        removeCallbacks(animate);removeCallbacks(contact);removeCallbacks(single);firstTap=0;
        patch.clear();body.grab(SystemClock.uptimeMillis());moving=false;
        bounds.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        setAlpha(0);position();
    }
    void duoRestore(float x,float y,boolean relocate){
        if(!duoHidden)return;
        duoHidden=false;
        bounds.flags&=~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        setAlpha(1);
        if(!attached||lost)return;
        if(relocate){
            body.move(x,y);body.launch(0,0,SystemClock.uptimeMillis());
            aiDrop=true;moving=true;lastFrame=System.nanoTime();position();postOnAnimation(animate);
        }else{
            restorePosition();position();postDelayed(contact,210);
        }
    }
    static void describe(JSONObject out)throws JSONException{
        DesktopPet p=instance;
        DuoOverlay.describe(out);
        out.put("petVisible",p!=null&&!p.lost).put("petError",failure)
            .put("petWindowAttached",p!=null&&p.windowAttached).put("petWindowVisible",p!=null&&p.windowVisible)
            .put("petWindowState",windowState).put("petWindowCreates",created)
            .put("petWindowCheckedAt",checkedAt).put("petWindowLastIssue",lastIssue);
        if(p!=null)out.put("petX",p.cx).put("petY",p.cy).put("petState",p.state)
            .put("petFrame",p.index).put("petMotions",p.shown)
            .put("petDrags",p.drags).put("petPokes",p.pokes).put("petOpens",p.opens)
            .put("petBounces",p.body.bounces).put("petLandings",p.body.landings)
            .put("petContact",p.patch.state).put("petCaptures",p.patch.captures).put("petReleases",p.patch.rebounds);
    }
    private DesktopPet(Touch s)throws IOException{
        super(s);service=s;wm=s.getSystemService(WindowManager.class);
        density=s.getResources().getDisplayMetrics().density;
        body=new PetMotion(density);
        PetArt cached=lastArt.get();
        art=cached==null?new PetArt(s):cached;
        lastArt=new java.lang.ref.WeakReference<>(art);
        slop=ViewConfiguration.get(s).getScaledTouchSlop();
        patch=new BellyPatch(s,wm,sampler);
        setContentDescription("手机大肥龙");setClickable(true);setFocusable(false);
    }
    private void measureArea(){
        var metrics=wm.getCurrentWindowMetrics();
        var insets=metrics.getWindowInsets().getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
        sw=metrics.getBounds().width();sh=metrics.getBounds().height();
        bounds.width=Math.max(1,Math.min(Math.round(108*density),Math.min(sw,sh)/3));
        bounds.height=Math.round(bounds.width*PetArt.H/(float)PetArt.W);
        body.limits(insets.left,insets.top,sw-insets.right-bounds.width,
            sh-insets.bottom-bounds.height-Math.round(34*density));
    }
    private void restorePosition(){
        var pref=service.getSharedPreferences("dragon",0);
        // In earlier internal builds only x was saved, and the resting place was always the floor.
        body.restore(pref.getFloat("x",.92f),pref.getFloat("y",1f),SystemClock.uptimeMillis());
    }
    private void savePosition(){
        service.getSharedPreferences("dragon",0).edit()
            .putFloat("x",body.xRatio()).putFloat("y",body.yRatio()).apply();
    }
    private void attach(){
        measureArea();restorePosition();
        try{PetJournal.get(service).endCombo();}catch(RuntimeException e){android.util.Log.e("DafeilongBridge","Combo reset failed",e);}
        position();patch.attach();wm.addView(this,bounds);attached=true;postDelayed(contact,430);
    }
    @Override protected void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        if(!attached)return;
        float rx=body.xRatio(),ry=body.yRatio();
        boolean inFlight=moving&&!pressed;
        if(pressed)cancelTouch();
        removeCallbacks(contact);patch.clear();measureArea();lastOutline=null;
        if(inFlight)body.move(body.left+rx*(body.right-body.left),body.top+ry*(body.bottom-body.top));
        else restorePosition();
        position();if(!inFlight)postDelayed(contact,450);
    }
    private void close(){
        removeCallbacks(animate);removeCallbacks(single);removeCallbacks(contact);removeCallbacks(redraw);
        if(attached){attached=false;try{wm.removeViewImmediate(this);}catch(RuntimeException ignored){}}
        try{patch.detach();}catch(RuntimeException ignored){}
    }
    private void position(){
        bounds.x=Math.round(body.x);bounds.y=Math.round(body.y);
        cx=bounds.x+bounds.width/2;cy=bounds.y+Math.round(.65f*bounds.height);
        if(attached){
            try{wm.updateViewLayout(this,bounds);}
            catch(RuntimeException e){missing(this,"layout_"+e.getClass().getSimpleName());return;}
            invalidate();
        }
    }
    private void restOnSurface(){
        if(attached&&!lost&&!duoHidden&&windowVisible&&(body.sleeping||dragging)&&awake(service)&&Bridge.running)
            patch.press(cx,bounds.y+Math.round(bounds.height*PetArt.AY/(float)PetArt.H),
                Math.round(bounds.width*1.13f),Math.round(57*density),sw,sh);
    }
    private void step(){
        if(!attached||lost||body.held)return;
        long now=System.nanoTime();
        int landed=body.landings,rebounded=body.floorRebounds;
        body.advance((now-lastFrame)/1_000_000_000f,SystemClock.uptimeMillis());lastFrame=now;
        if(!aiDrop){
            if(body.landings>landed)PetJournal.record(service,"land");
            for(int j=rebounded;j<body.floorRebounds;j++)PetJournal.record(service,"rebound");
        }
        position();
        if(!body.sleeping)postOnAnimation(animate);
        else{
            moving=false;aiDrop=false;
            savePosition();
            restOnSurface();
        }
    }
    private void cancelTouch(){
        removeCallbacks(animate);removeCallbacks(single);removeCallbacks(contact);
        firstTap=0;pressed=dragging=moving=false;
        if(body.held){
            patch.clear();restorePosition();position();
        }
        if(attached&&body.sleeping)postDelayed(contact,210);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        long time=e.getEventTime();
        if(action==MotionEvent.ACTION_DOWN){
            aiDrop=false;
            if(pressed)cancelTouch();
            finger=e.getPointerId(0);downAt=time;
            pressed=true;dragging=false;startX=e.getRawX();startY=e.getRawY();
            dx=startX-body.x;dy=startY-body.y;
            removeCallbacks(animate);
            if(firstTap>0)removeCallbacks(single);
            if(moving)body.grab(time);
            return true;
        }
        if(!pressed)return true;
        int i=e.findPointerIndex(finger);
        boolean up=action==MotionEvent.ACTION_UP||
            action==MotionEvent.ACTION_POINTER_UP&&e.getPointerId(e.getActionIndex())==finger;
        if(action==MotionEvent.ACTION_CANCEL||i<0||
             (up&&Build.VERSION.SDK_INT>=33&&(e.getFlags()&MotionEvent.FLAG_CANCELED)!=0)){
            cancelTouch();return true;
        }
        float x=e.getRawX(i),y=e.getRawY(i);
        if(!dragging&&Math.hypot(x-startX,y-startY)>slop){
            if(!body.held)body.grab(downAt);
            dragging=true;firstTap=0;drags++;pokeAt=0;shown=0;
            PetJournal.record(service,"lift");
        }
        if(dragging){
            // The overlay itself moves between events. Convert coalesced positions
            // in this batch back to display space before estimating release speed.
            float ox=x-e.getX(i)-dx,oy=y-e.getY(i)-dy;
            for(int j=0;j<e.getHistorySize();j++)
                body.drag(e.getHistoricalX(i,j)+ox,e.getHistoricalY(i,j)+oy,e.getHistoricalEventTime(j));
            float oldX=body.x,oldY=body.y;
            body.drag(x-dx,y-dy,time);
            if(body.x!=oldX||body.y!=oldY){patch.lift();position();}
            removeCallbacks(contact);
            if(!up)postDelayed(contact,210);
        }
        if(up){
            pressed=false;
            if(dragging||moving){
                body.release(time);dragging=false;moving=!body.sleeping;
                if(moving){
                    PetJournal.record(service,"throw");
                    patch.lift();lastFrame=System.nanoTime();postOnAnimation(animate);
                }else{
                    savePosition();position();
                    if(!patch.state.equals("compressed"))postDelayed(contact,130);
                }
            }else performClick();
        }
        return true;
    }
    @Override public boolean performClick(){
        super.performClick();
        long now=SystemClock.uptimeMillis();
        removeCallbacks(single);
        if(firstTap!=0&&now-firstTap<=ViewConfiguration.getDoubleTapTimeout()+100){
            firstTap=0;pokeAt=0;invalidate();
            if(DotLauncher.open(service)){opens++;PetJournal.record(service,"open");}
            else Toast.makeText(service,"未找到 ChatGPT",Toast.LENGTH_SHORT).show();
        }else{
            firstTap=now;postDelayed(single,ViewConfiguration.getDoubleTapTimeout());
        }
        return true;
    }
    @Override protected void onDraw(Canvas canvas){
        if(!attached||lost)return;
        long now=SystemClock.uptimeMillis();
        PetArt.Frame frame=art.select(body,now,pokeAt,busyUntil>now,Bridge.paired);
        art.paint(canvas,frame,getWidth(),getHeight());
        state=art.visible;index=frame.index();
        shown|=switch(state){case "lift"->1;case "toss"->2;case "fall"->4;case "land"->8;default->0;};
        if(Build.VERSION.SDK_INT>=33&&getRootSurfaceControl()!=null){
            Region r=art.outline(frame,getWidth(),getHeight());
            if(r!=lastOutline){
                try{getRootSurfaceControl().setTouchableRegion(r);lastOutline=r;}
                catch(RuntimeException e){missing(this,"surface_"+e.getClass().getSimpleName());return;}
            }
        }
        removeCallbacks(redraw);
        if(!moving||body.held)postDelayed(redraw,frame.delay());
    }
}
