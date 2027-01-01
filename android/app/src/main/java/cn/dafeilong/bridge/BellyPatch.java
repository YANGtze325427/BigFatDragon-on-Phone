package cn.dafeilong.bridge;

import android.accessibilityservice.AccessibilityService;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.concurrent.Executor;

// Window-local visual effect. Only a small contact patch is held in memory.
// Its surface never receives touches. Actual icon layout stays with the launcher.
final class BellyPatch extends View {
    static final int COLS=18,ROWS=16;
    private final float[] grid=new float[2*(COLS+1)*(ROWS+1)];
    private final Touch service;
    private final WindowManager wm;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final WindowManager.LayoutParams params;
    private final Executor executor;
    private Bitmap pixels;
    private volatile int serial;
    private long start;
    private boolean releasing,attached;
    private float from,amount;
    volatile int captures,rebounds;
    volatile String state="idle";
    BellyPatch(Touch service,WindowManager wm,Executor executor){
        super(service);this.service=service;this.wm=wm;this.executor=executor;
        params=DesktopPet.layout("大肥龙接触效果",true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void attach(){wm.addView(this,params);attached=true;}
    @Override protected void onDetachedFromWindow(){
        DesktopPet.missing(this,"patch_detached");super.onDetachedFromWindow();
    }
    void detach(){
        clear();
        if(attached){attached=false;wm.removeViewImmediate(this);}
    }
    void clear(){
        serial++;ui.removeCallbacks(verify);sampledArea=null;sampledSource=null;
        // A displayed bitmap may still be referenced by the render thread.
        // Only never-displayed, rejected captures are recycled synchronously.
        pixels=null;amount=0;releasing=false;state="idle";invalidate();
    }
    void lift(){
        if(releasing||state.equals("idle"))return;
        if(pixels==null){clear();return;}
        serial++;ui.removeCallbacks(verify);from=amount;start=SystemClock.uptimeMillis();releasing=true;
        state="releasing";rebounds++;postInvalidateOnAnimation();
    }
    private boolean current(int ticket){
        return ticket==serial&&attached&&Touch.active==service&&Bridge.running&&DesktopPet.awake(service);
    }
    // Select the largest actually visible region covered by a capturable application or IME.
    // A keyboard is itself a valid source; never paste an obscured app screenshot over it.
    record Source(int id,int layer,Rect bounds,Rect visible){
        Source(int id,int layer,Rect bounds){this(id,layer,bounds,new Rect(bounds));}
    }
    static boolean ownOverlay(AccessibilityWindowInfo w){
        return w.getType()==AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY&&
            (DuoOverlay.TITLE.contentEquals(String.valueOf(w.getTitle()))||
             DotBubble.TITLE.contentEquals(String.valueOf(w.getTitle()))||
             "手机大肥龙".contentEquals(String.valueOf(w.getTitle()))||
             "大肥龙接触效果".contentEquals(String.valueOf(w.getTitle())));
    }
    static Source exposed(java.util.List<AccessibilityWindowInfo> windows,Rect area){
        Source selected=null;long best=0;
        for(AccessibilityWindowInfo w:windows){
            if(w.getDisplayId()!=0||(w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION&&
                w.getType()!=AccessibilityWindowInfo.TYPE_INPUT_METHOD))continue;
            Rect bounds=new Rect();w.getBoundsInScreen(bounds);
            Rect intersection=new Rect(bounds);if(!intersection.intersect(area))continue;
            Region visible=new Region(intersection);
            for(AccessibilityWindowInfo above:windows){
                if(above.getDisplayId()!=0||above.getId()==w.getId()||above.getLayer()<=w.getLayer()||ownOverlay(above))continue;
                Rect obs=new Rect();above.getBoundsInScreen(obs);visible.op(obs,Region.Op.DIFFERENCE);
            }
            RegionIterator parts=new RegionIterator(visible);Rect rect=new Rect();
            while(parts.next(rect)){
                long size=(long)rect.width()*rect.height();
                if(size>best||(size==best&&selected!=null&&w.getLayer()>selected.layer())){
                    selected=new Source(w.getId(),w.getLayer(),bounds,new Rect(rect));best=size;
                }
            }
        }
        return selected;
    }
    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets){
        boolean ime=insets.isVisible(WindowInsets.Type.ime());
        if(ime!=imeShown){
            imeShown=ime;
            if(attached)DesktopPet.sceneChanged(this);
        }
        return super.onApplyWindowInsets(insets);
    }
    private boolean imeShown;
    /** Content outside the small patch cannot change its captured pixels. */
    boolean affected(android.view.accessibility.AccessibilityEvent e){
        if(sampledArea==null)return true;
        if(sampledSource!=null&&e.getWindowId()>=0&&e.getWindowId()!=sampledSource.id())return false;
        var node=e.getSource();
        if(node==null)return true;
        Rect changed=new Rect();node.getBoundsInScreen(changed);
        return changed.isEmpty()||Rect.intersects(changed,sampledArea);
    }
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable verify=this::verifyScene;
    private Rect sampledArea;
    private Source sampledSource;
    private void verifyScene(){
        final int ticket=serial;
        final Rect area=sampledArea;
        final Source target=sampledSource;
        if(area==null||target==null)return;
        if(!current(ticket)){clear();return;}
        executor.execute(()->{
            boolean good=false;
            try{good=target.equals(exposed(service.getWindows(),area));}
            catch(RuntimeException ignored){/* no reliable foreground */}
            final boolean same=good;
            ui.post(()->{
                if(ticket!=serial)return;
                if(!same||!current(ticket))DesktopPet.sceneChanged(this);
                else ui.postDelayed(verify,900);
            });
        });
    }
    private void rejected(int ticket,String reason){
        ui.post(()->{
            if(!current(ticket))return;
            state="shadow_"+reason;
            if(reason.equals("capture_"+AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT))
                ui.postDelayed(()->{if(current(ticket))DesktopPet.sceneChanged(this);},400);
        });
    }
    void press(int center,int baseline,int width,int height,int screenW,int screenH){
        clear();
        if(!attached||!DesktopPet.awake(service))return;
        int ticket=serial;
        int left=Math.max(0,center-width/2);
        int right=Math.min(screenW,center+width/2);
        int top=Math.max(0,baseline-height/3);
        int bottom=Math.min(screenH,top+height);
        if(right<=left||bottom<=top)return;
        if(params.x!=left||params.y!=top||params.width!=right-left||params.height!=bottom-top){
            params.x=left;params.y=top;params.width=right-left;params.height=bottom-top;
            try{wm.updateViewLayout(this,params);}
            catch(RuntimeException e){state="unavailable";DesktopPet.missing(this,"patch_layout_"+e.getClass().getSimpleName());return;}
        }
        start=SystemClock.uptimeMillis();state="shadow";invalidate();
        if(Build.VERSION.SDK_INT<34)return;
        final Rect area=new Rect(left,top,right,bottom);
        final long requested=start;
        executor.execute(()->{
            try{
                Source source=exposed(service.getWindows(),area);
                if(source==null){rejected(ticket,"covered");return;}
                if(ticket!=serial)return;
                service.takeScreenshotOfWindow(source.id(),executor,new AccessibilityService.TakeScreenshotCallback(){
                    @Override public void onFailure(int code){rejected(ticket,"capture_"+code);}
                    @Override public void onSuccess(AccessibilityService.ScreenshotResult shot){
                        try(var buffer=shot.getHardwareBuffer()){
                            if(ticket!=serial)return;
                            Bitmap hardware=Bitmap.wrapHardwareBuffer(buffer,shot.getColorSpace());
                            if(hardware==null){rejected(ticket,"buffer");return;}
                            try{
                                Rect b=source.bounds();
                                if(hardware.getWidth()!=b.width()||hardware.getHeight()!=b.height()){
                                    rejected(ticket,"geometry");return;
                                }
                                Rect v=source.visible();
                                Bitmap crop=Bitmap.createBitmap(hardware,v.left-b.left,v.top-b.top,v.width(),v.height());
                                Bitmap data;
                                try{
                                    Bitmap copied=crop.copy(Bitmap.Config.ARGB_8888,false);
                                    if(copied==null){rejected(ticket,"copy");return;}
                                    if(v.equals(area))data=copied;
                                    else{
                                        data=Bitmap.createBitmap(area.width(),area.height(),Bitmap.Config.ARGB_8888);
                                        new Canvas(data).drawBitmap(copied,v.left-area.left,v.top-area.top,null);copied.recycle();
                                    }
                                }finally{if(crop!=hardware)crop.recycle();}
                                if(ticket!=serial||!source.equals(exposed(service.getWindows(),area))){
                                    data.recycle();rejected(ticket,"changed");return;
                                }
                                ui.post(()->accept(ticket,requested,area,source,data));
                            }finally{hardware.recycle();}
                        }catch(RuntimeException e){rejected(ticket,e.getClass().getSimpleName());}
                    }
                });
            }catch(RuntimeException e){rejected(ticket,e.getClass().getSimpleName());}
        });
    }
    void accept(int ticket,long requested,Rect area,Source source,Bitmap data){
        long now=SystemClock.uptimeMillis();
        if(!current(ticket)){
            data.recycle();return;
        }
        pixels=data;captures++;state="compressed";sampledArea=area;sampledSource=source;
        start=now;invalidate();ui.postDelayed(verify,350);
    }
    // Alpha ramps to zero on all four sides. Mesh geometry also returns to
    // its exact undistorted edge coordinates so no rectangular seam remains.
    static int[] feather(int cols,int rows){
        int[] colors=new int[(cols+1)*(rows+1)];
        for(int y=0;y<=rows;y++)for(int x=0;x<=cols;x++){
            float f=Math.min(1,Math.min(Math.min(x,cols-x)/3f,Math.min(y,rows-y)/3f));
            colors[y*(cols+1)+x]=Color.argb(Math.round(255*f*f*(3-2*f)),255,255,255);
        }
        return colors;
    }
    static final int[] ALPHA=feather(COLS,ROWS);
    static void mesh(float[] xy,int cols,int rows,int w,int h,float pressure){
        int j=0;
        for(int y=0;y<=rows;y++){
            float v=y/(float)rows;
            for(int x=0;x<=cols;x++){
                float u=x/(float)cols;
                float falloff=(float)Math.sin(u*Math.PI);
                float weight=pressure*falloff*falloff*4*v*(1-v);
                xy[j++]=w*(u+.14f*(u-.5f)*weight);
                xy[j++]=h*(v+.237f*weight);
            }
        }
    }
    static float amount(boolean releasing,float from,float elapsed){
        float phase=Math.max(0,Math.min(1,elapsed));
        return releasing?from*(1-phase)*(1-phase)*(float)Math.cos(phase*Math.PI*1.8)
            :1-(float)Math.pow(1-phase,3);
    }
    @Override protected void onDraw(Canvas canvas){
        if(state.equals("idle"))return;
        float phase=Math.min(1,(SystemClock.uptimeMillis()-start)/(releasing?310f:200f));
        if(releasing&&phase>=1){clear();return;}
        amount=amount(releasing,from,phase);
        int w=getWidth(),h=getHeight();
        if(pixels!=null&&w==pixels.getWidth()&&h==pixels.getHeight()){
            mesh(grid,COLS,ROWS,w,h,amount);paint.setColor(Color.WHITE);
            canvas.drawBitmapMesh(pixels,COLS,ROWS,grid,0,ALPHA,0,paint);
        }
        paint.setColor(Color.argb(Math.round(48*Math.max(0,amount)),58,29,81));
        canvas.drawOval(w*.13f,h*.275f,w*.87f,h*.45f,paint);
        if(phase<1)postInvalidateOnAnimation();
    }
}
