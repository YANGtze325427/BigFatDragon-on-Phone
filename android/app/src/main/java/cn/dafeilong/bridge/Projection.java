package cn.dafeilong.bridge;

import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.*;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.*;

// TouchLab CaptureService: one consent, one display. Reattach a fresh reader per request
// so a static screen cannot return an image acquired before a command.
final class Projection extends MediaProjection.Callback implements AutoCloseable {
    private final MediaProjection projection;
    private final VirtualDisplay display;
    private final int dpi;
    private final boolean choose;
    private final Runnable stop;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed,visible=true;
    private volatile long size;
    Projection(MediaProjection p,Geometry g,int density,boolean choose,Runnable onStop){
        projection=p;dpi=density;this.choose=choose;stop=onStop;
        p.registerCallback(this,main);
        display=p.createVirtualDisplay("大肥龙 · 按需共享",g.w(),g.h(),dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,main);
        if(display==null)throw new IllegalStateException();
    }
    @Override public void onStop(){if(!closed)stop.run();}
    @Override public void onCapturedContentVisibilityChanged(boolean v){visible=v;}
    @Override public synchronized void onCapturedContentResize(int w,int h){
        size=((long)w<<32)|(h&0xffffffffL);
        android.util.Log.i("DafeilongBridge","Captured content "+w+"x"+h);
        notifyAll();
    }
    private void available()throws Touch.Refusal{
        if(closed||!visible)throw new Touch.Refusal("SHARE_NOT_VISIBLE");
    }
    private synchronized void awaitGeometry(Geometry g,long deadline)throws Touch.Refusal,InterruptedException{
        long expected=((long)g.width()<<32)|g.height();
        while(!choose&&!closed&&size!=0&&size!=expected){
            long left=deadline-SystemClock.uptimeMillis();
            if(left<=0)break;
            wait(left);
        }
        verify(g);
    }
    private void verify(Geometry g)throws Touch.Refusal{
        long expected=((long)g.width()<<32)|g.height();
        if(closed||!visible)throw new Touch.Refusal("SHARE_NOT_VISIBLE");
        if(!choose&&size!=0 && size!=expected)throw new Touch.Refusal("SHARE_FULL_DISPLAY");
    }
    String take(Touch.Page page,boolean png,int quality)throws Exception{
        Geometry g=page.geo();available();
        try(ImageReader reader=ImageReader.newInstance(g.w(),g.h(),PixelFormat.RGBA_8888,3)){
            CountDownLatch ready=new CountDownLatch(1);
            reader.setOnImageAvailableListener(r->ready.countDown(),main);
            try {
                synchronized(this){
                    // A detached reader leaves some devices reporting the last orientation.
                    // Resize first, then validate the actual content before exporting pixels.
                    available();display.resize(g.w(),g.h(),dpi);display.setSurface(reader.getSurface());
                }
                long deadline=SystemClock.uptimeMillis()+2100;
                if(!ready.await(2100,TimeUnit.MILLISECONDS))throw new Touch.Refusal("FRAME_TIMEOUT");
                awaitGeometry(g,deadline);
                try(Image image=reader.acquireLatestImage()){
                    verify(g);
                    if(image==null)throw new Touch.Refusal("FRAME_MISSING");
                    var plane=image.getPlanes()[0];
                    if(plane.getPixelStride()!=4)throw new Touch.Refusal("PIXEL_FORMAT");
                    int stride=plane.getRowStride(),row=g.w()*4;
                    java.nio.ByteBuffer pixels=plane.getBuffer();
                    Bitmap b=Bitmap.createBitmap(g.w(),g.h(),Bitmap.Config.ARGB_8888);
                    try {
                        if(stride==row)b.copyPixelsFromBuffer(pixels);
                        else {
                            var tight=java.nio.ByteBuffer.allocate(row*g.h());
                            for(int i=0;i<g.h();i++){
                                pixels.limit(i*stride+row).position(i*stride);tight.put(pixels);
                            }
                            tight.flip();b.copyPixelsFromBuffer(tight);
                        }
                        long dimensions=size;
                        if(choose&&dimensions!=0&&page.view()!=null){
                            Rect window=page.view().windowBounds;
                            int contentWidth=(int)(dimensions>>>32),contentHeight=(int)dimensions;
                            if(matchesWindow(window,g,contentWidth,contentHeight)){
                                Bitmap positioned=Bitmap.createBitmap(g.w(),g.h(),Bitmap.Config.ARGB_8888);
                                try{
                                    Canvas canvas=new Canvas(positioned);
                                    canvas.drawColor(Color.BLACK);
                                    canvas.drawBitmap(b,capturedRect(g,contentWidth,contentHeight),window,new Paint(Paint.FILTER_BITMAP_FLAG));
                                    return encode(positioned,page,png,quality);
                                }finally{positioned.recycle();}
                            }
                        }
                        return encode(b,page,png,quality);
                    } finally {b.recycle();}
                }
            } finally {
                reader.setOnImageAvailableListener(null,null);
                synchronized(this){if(!closed)display.setSurface(null);}
            }
        }
    }
    static boolean matchesWindow(Rect window,Geometry g,int w,int h){
        return w>0&&h>0&&(w!=g.width()||h!=g.height())&&window.width()==w&&window.height()==h;
    }
    static Rect capturedRect(Geometry g,int w,int h){
        // MediaProjection scales the chosen content uniformly and centres it.
        double scale=Math.min(g.w()/(double)w,g.h()/(double)h);
        int width=(int)Math.round(scale*w),height=(int)Math.round(scale*h);
        int x=(g.w()-width)/2,y=(g.h()-height)/2;
        return new Rect(x,y,x+width,y+height);
    }
    static String encode(Bitmap b,Touch.Page page) throws Exception{
        return encode(b,page,false,82);
    }
    static String encode(Bitmap b,Touch.Page page,boolean png,int quality)throws Exception{
        Geometry g=page.geo();Canvas c=new Canvas(b); Paint mask=new Paint();mask.setColor(Color.BLACK);
        Rect r=page.bounds();
        c.save();c.clipOutRect(g.left(r.left),g.top(r.top),g.left(r.right),g.top(r.bottom));c.drawColor(Color.BLACK);c.restore();
        for(Rect o:page.overlays())c.drawRect(g.left(o.left),g.top(o.top),g.left(o.right),g.top(o.bottom),mask);
        if(page.view()!=null)for(Rect o:page.view().mask)
            c.drawRect(g.left(o.left),g.top(o.top),g.left(o.right)+1,g.top(o.bottom)+1,mask);
        var data=new ByteArrayOutputStream();
        if(!b.compress(png?Bitmap.CompressFormat.PNG:Bitmap.CompressFormat.JPEG,quality,data))throw new Touch.Refusal("ENCODE_FAILED");
        return Base64.encodeToString(data.toByteArray(),Base64.NO_WRAP);
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;notifyAll();projection.unregisterCallback(this);display.release();projection.stop();
    }
}
