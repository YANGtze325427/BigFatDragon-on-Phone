package cn.dafeilong.bridge;

import android.graphics.*;
import android.os.*;
import android.view.*;
import java.util.concurrent.*;

/** A real gesture has one visual session. Its contact starts only after the approach. */
final class DuoOverlay extends View {
    static final String TITLE="Dafeilong duo touch";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static DuoArt cache;
    private static volatile float lastX=Float.NaN,lastY=Float.NaN;
    private static volatile int lastWidth,lastHeight;
    private static volatile DuoOverlay current;
    private final DesktopPet pet;
    private final WindowManager wm;
    private final DuoArt art;
    private final PathMeasure path;
    private final float[] point=new float[2],start=new float[2],end=new float[2];
    private final float scale,anchorX,anchorY,fromX,fromY,handX,handY;
    private final int width,height;
    private final boolean mirror,swipe;
    private final long duration,approach,carry,preparation,created;
    private long contact=-1,released=-1;
    private boolean hidden,ended,success;
    private final CompletableFuture<Boolean> ready=new CompletableFuture<>();
    private final CompletableFuture<Void> done=new CompletableFuture<>();
    private final int[] location=new int[2];
    private volatile String phase="approach";
    private boolean chained;
    private float chainX,chainY;
    private long chainStarted,chainTravel;
    private CompletableFuture<Boolean> chainReady;
    private volatile int sequenceIndex,sequenceTotal;
    private static volatile int lastSequenceCompleted;
    static void describe(org.json.JSONObject out)throws org.json.JSONException{
        DuoOverlay layer=current;
        out.put("duoPhase",layer==null?"idle":layer.phase);
        out.put("duoSequenceSupported",true).put("duoSequenceCompleted",lastSequenceCompleted);
        if(layer!=null&&layer.sequenceTotal>0)
            out.put("duoSequenceStep",layer.sequenceIndex).put("duoSequenceTotal",layer.sequenceTotal);
        if(layer!=null)out.put("duoOrigin",new org.json.JSONArray().put(layer.fromX).put(layer.fromY));
        if(Float.isFinite(lastX))out.put("duoLastEndpoint",new org.json.JSONArray().put(lastX).put(lastY));
    }

    private static DuoArt load(Touch service)throws Exception{
        synchronized(DuoOverlay.class){if(cache==null)cache=new DuoArt(service);return cache;}
    }
    static DuoOverlay prepare(Touch service,Path line,float x,float y,float x2,float y2,long ms)throws InterruptedException{
        if(!DesktopPet.mayAnimate(service))return null;
        DuoArt a;
        try{a=load(service);}catch(Exception e){android.util.Log.e("DafeilongBridge","Duo art",e);return null;}
        CompletableFuture<DuoOverlay> opened=new CompletableFuture<>();
        MAIN.post(()->{
            DesktopPet pet=DesktopPet.forDuo(service);
            if(pet==null||opened.isCancelled()){opened.complete(null);return;}
            try{
                DuoOverlay layer=new DuoOverlay(service,pet,a,line,x,y,x2,y2,ms);
                layer.attach();if(!opened.complete(layer))layer.close();
            }catch(RuntimeException e){android.util.Log.e("DafeilongBridge","Duo overlay",e);opened.complete(null);}
        });
        DuoOverlay layer=null;
        try{
            layer=opened.get(3,TimeUnit.SECONDS);
            if(layer==null)return null;
            if(!layer.ready.get(5,TimeUnit.SECONDS)){layer.cancel();return null;}
            return layer;
        }catch(TimeoutException|ExecutionException e){
            opened.cancel(false);if(layer!=null)layer.cancel();return null;
        }catch(InterruptedException e){opened.cancel(false);if(layer!=null)layer.cancel();throw e;}
    }
    private DuoOverlay(Touch service,DesktopPet pet,DuoArt a,Path line,float x,float y,float x2,float y2,long ms){
        super(service);this.pet=pet;art=a;wm=service.getSystemService(WindowManager.class);
        var surface=pet.duoBounds();width=surface[4];height=surface[5];
        scale=surface[2]/(float)DuoArt.SW;
        path=new PathMeasure(line,false);swipe=path.getLength()>0;
        start[0]=x;start[1]=y;end[0]=x2;end[1]=y2;duration=ms;
        mirror=x>width*.57f;
        DuoArt.Pose grab=art.clip("grab").at(0);
        anchorX=DuoArt.anchorX(surface[0],grab,scale,mirror);
        anchorY=DuoArt.anchorY(surface[1],grab,scale);
        handX=anchorX+(mirror?-1:1)*(grab.bx()+grab.gx())*scale;
        handY=anchorY+(grab.by()+grab.gy())*scale;
        PointF origin=startPoint(handX,handY,width,height);
        fromX=origin.x;fromY=origin.y;
        approach=travel(fromX,fromY,handX,handY,scale);
        carry=travel(anchorX,anchorY,x,y,scale);
        preparation=approach+art.clip("grab").length()+carry+(swipe?art.clip("reach").length():320);
        created=SystemClock.uptimeMillis();
        setContentDescription(null);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    static long travel(float x,float y,float ex,float ey,float scale){
        float distance=(float)Math.hypot(ex-x,ey-y);
        return distance<2?0:Math.round(Math.min(700,Math.max(120,distance/(1.8f*scale))));
    }
    static long chainTravel(float x,float y,float ex,float ey,float scale){
        float distance=(float)Math.hypot(ex-x,ey-y);
        return distance<2?0:Math.round(Math.min(320,Math.max(65,distance/(3.8f*scale))));
    }
    void startSequence(int count){sequenceTotal=count;sequenceIndex=1;lastSequenceCompleted=0;}
    static void sequenceCompleted(int n){lastSequenceCompleted=n;}
    boolean advanceTap(float x,float y,int index)throws InterruptedException{
        var next=new CompletableFuture<Boolean>();
        MAIN.post(()->{
            if(ended){next.complete(false);return;}
            chainX=start[0];chainY=start[1];
            start[0]=end[0]=x;start[1]=end[1]=y;
            chainTravel=chainTravel(chainX,chainY,x,y,scale);
            chainStarted=SystemClock.uptimeMillis();
            contact=-1;chained=true;sequenceIndex=index;chainReady=next;
            invalidate();
        });
        try{return next.get(3,TimeUnit.SECONDS);}
        catch(TimeoutException|ExecutionException e){cancel();return false;}
    }
    static float mix(float a,float b,float t){return a+(b-a)*Math.max(0,Math.min(1,t));}
    static void remember(float x,float y,int w,int h){
        MAIN.post(()->{lastX=x;lastY=y;lastWidth=w;lastHeight=h;});
    }
    static PointF startPoint(float fallbackX,float fallbackY,int w,int h){
        return Float.isFinite(lastX)&&lastWidth==w&&lastHeight==h?
            new PointF(lastX,lastY):new PointF(fallbackX,fallbackY);
    }
    private void attach(){
        var p=DesktopPet.layout(TITLE,true);p.width=width;p.height=height;
        wm.addView(this,p);
        current=this;
    }
    @Override protected void onDraw(Canvas canvas){
        if(ended)return;
        if(!pet.duoAvailable()){close();return;}
        getLocationOnScreen(location);canvas.save();canvas.translate(-location[0],-location[1]);
        long now=SystemClock.uptimeMillis(),t=now-created;
        long grabLen=art.clip("grab").length();
        if(chained&&released<0){
            long elapsed=now-chainStarted;
            if(elapsed<chainTravel){
                phase="move";
                float f=elapsed/(float)chainTravel;
                art.draw(canvas,art.clip("move").at(elapsed),mix(chainX,start[0],f),mix(chainY,start[1],f),scale,mirror);
            }else if(contact<0){
                phase="ready";
                art.draw(canvas,art.clip("tap").at(320),start[0],start[1],scale,mirror);
                if(chainReady!=null)chainReady.complete(true);
            }else{
                phase="contact";
                sample(Math.max(0,now-contact));
                art.draw(canvas,art.clip("tap").at(320+Math.min(179,Math.max(0,now-contact))),point[0],point[1],scale,mirror);
            }
        }else if(t<approach){
            phase="approach";
            float f=t/(float)approach;
            art.adult(canvas,art.clip("grab").at(0),mix(fromX,handX,f),mix(fromY,handY,f),scale,mirror);
        }else{
            if(!hidden){pet.duoHide();hidden=true;}
            if(t<approach+grabLen){
                phase="grab";
                art.draw(canvas,art.clip("grab").at(t-approach),anchorX,anchorY,scale,mirror);
            }else if(t<approach+grabLen+carry){
                phase="move";
                long elapsed=t-approach-grabLen;float f=elapsed/(float)carry;
                art.draw(canvas,art.clip("move").at(elapsed),mix(anchorX,start[0],f),mix(anchorY,start[1],f),scale,mirror);
            }else if(t<preparation){
                phase="prepare";
                long elapsed=t-approach-grabLen-carry;
                art.draw(canvas,art.clip(swipe?"reach":"tap").at(elapsed),start[0],start[1],scale,mirror);
            }else if(contact<0){
                phase="ready";
                art.draw(canvas,art.clip(swipe?"slide":"tap").at(swipe?0:320),start[0],start[1],scale,mirror);
                ready.complete(true);
            }else if(released<0){
                phase="contact";
                long elapsed=Math.max(0,now-contact);
                sample(elapsed);
                art.draw(canvas,art.clip(swipe?"slide":"tap").at(swipe?elapsed:320+Math.min(179,elapsed)),
                    point[0],point[1],scale,mirror);
            }else{
                phase="release";
                long elapsed=now-released;
                long tail=swipe?0:200;
                float x=success?end[0]:point[0],y=success?end[1]:point[1];
                if(elapsed<tail)art.draw(canvas,art.clip("tap").at(500+elapsed),x,y,scale,mirror);
                else if(elapsed<tail+art.clip("release").length())
                    art.draw(canvas,art.clip("release").at(elapsed-tail),x,y,scale,mirror);
                else{
                    DuoArt.Pose f=art.clip("release").at(art.clip("release").length()-1);
                    pet.duoRestore(DuoArt.originX(x,f,scale,mirror),DuoArt.originY(y,f,scale),true);
                    hidden=false;canvas.restore();close();return;
                }
            }
        }
        canvas.restore();postInvalidateOnAnimation();
    }
    private void sample(long elapsed){
        if(swipe){
            float fraction=Math.min(1f,elapsed/(float)Math.max(1,duration));
            path.getPosTan(path.getLength()*fraction,point,null);
        }else{point[0]=start[0];point[1]=start[1];}
    }
    void begin()throws InterruptedException{
        CompletableFuture<Void> started=new CompletableFuture<>();
        MAIN.post(()->{if(!ended){contact=SystemClock.uptimeMillis();sample(0);}started.complete(null);});
        try{started.get();}catch(ExecutionException e){throw new IllegalStateException(e);}
    }
    void finish(boolean completed)throws InterruptedException{
        MAIN.post(()->{
            if(ended)return;
            success=completed;released=SystemClock.uptimeMillis();sample(Math.max(0,released-contact));
            if(completed&&!swipe)released=Math.max(released,contact+180);
            invalidate();
        });
        try{done.get(3,TimeUnit.SECONDS);}catch(TimeoutException|ExecutionException e){cancel();}
    }
    void cancel(){MAIN.post(this::close);}
    private void close(){
        if(ended)return;ended=true;
        if(current==this)current=null;
        if(hidden){pet.duoRestore(0,0,false);hidden=false;}
        try{if(getParent()!=null)wm.removeViewImmediate(this);}catch(RuntimeException ignored){}
        ready.complete(false);if(chainReady!=null)chainReady.complete(false);done.complete(null);
    }
    @Override protected void onDetachedFromWindow(){super.onDetachedFromWindow();if(current==this)current=null;if(!ended){ended=true;if(hidden)pet.duoRestore(0,0,false);ready.complete(false);if(chainReady!=null)chainReady.complete(false);done.complete(null);}}
}
