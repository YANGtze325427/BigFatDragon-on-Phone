package cn.dafeilong.bridge;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** Coordinates from the approved v3.3 asset pack; both layers share one anchor. */
final class DuoArt {
    static final String BASE="dafeilong/duo/";
    static final int BW=352,BH=384,SW=192,SH=208;
    record Pose(Bitmap big,Bitmap small,int index,int duration,boolean attached,boolean touching,
                float gx,float gy,float tx,float ty,float px,float py,float gapX,float gapY,float offsetX,float offsetY) {
        float sx(){return offsetX-px;}
        float sy(){return offsetY-py;}
        float bx(){return sx()+tx+gapX-gx;}
        float by(){return sy()+ty+gapY-gy;}
    }
    record Clip(Pose[] poses,int length,boolean loop) {
        Pose at(long time){
            long t=loop?Math.max(0,time)%length:Math.max(0,Math.min(time,length-1));
            for(Pose p:poses){if(t<p.duration)return p;t-=p.duration;}
            return poses[poses.length-1];
        }
    }
    private final Map<String,Clip> clips=new HashMap<>();
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src=new Rect();
    private final RectF dst=new RectF();
    DuoArt(Context c)throws Exception {
        JSONObject root;
        try(InputStream in=c.getAssets().open(BASE+"animation.json")){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buffer=new byte[8192];int n;
            while((n=in.read(buffer))!=-1)bytes.write(buffer,0,n);
            root=new JSONObject(bytes.toString("UTF-8"));
        }
        JSONObject variant=root.getJSONObject("variants").getJSONObject("squeeze");
        Map<String,Bitmap> sheets=new HashMap<>();
        for(String action:List.of("grab","move","tap","reach","slide","release")){
            JSONObject clip=variant.getJSONObject(action);
            JSONArray frames=clip.getJSONArray("frames");Pose[] poses=new Pose[frames.length()];
            int duration=0;
            for(int i=0;i<poses.length;i++){
                JSONObject f=frames.getJSONObject(i);
                Bitmap big=load(c,sheets,f.getString("bigSheet")),small=load(c,sheets,f.getString("smallSheet"));
                poses[i]=new Pose(big,small,f.getInt("index"),f.getInt("durationMs"),f.getBoolean("attached"),
                    f.getBoolean("touching"),xy(f,"grip",0),xy(f,"grip",1),xy(f,"tuft",0),xy(f,"tuft",1),
                    xy(f,"tip",0),xy(f,"tip",1),xy(f,"gripGap",0),xy(f,"gripGap",1),
                    xy(f,"tipOffset",0),xy(f,"tipOffset",1));
                duration+=poses[i].duration;
            }
            clips.put(action,new Clip(poses,duration,clip.getBoolean("loop")));
        }
    }
    private static float xy(JSONObject f,String key,int i)throws JSONException{return (float)f.getJSONArray(key).getDouble(i);}
    private static Bitmap load(Context c,Map<String,Bitmap> cache,String path)throws IOException{
        Bitmap b=cache.get(path);
        if(b==null){try(InputStream in=c.getAssets().open(BASE+path)){
            b=BitmapFactory.decodeStream(in);
        }if(b==null)throw new IOException(path);cache.put(path,b);}
        return b;
    }
    Clip clip(String name){return clips.get(name);}
    private void layer(Canvas c,Bitmap sheet,int i,int w,int h,float x,float y){
        src.set(w*i,0,w*(i+1),h);dst.set(x,y,x+w,y+h);c.drawBitmap(sheet,src,dst,paint);
    }
    void adult(Canvas c,Pose p,float x,float y,float s,boolean mirror){
        int n=c.save();c.translate(x,y);c.scale(mirror?-s:s,s);
        layer(c,p.big,p.index,BW,BH,-p.gx,-p.gy);c.restoreToCount(n);
    }
    void draw(Canvas c,Pose p,float x,float y,float s,boolean mirror){
        int n=c.save();c.translate(x,y);c.scale(mirror?-s:s,s);
        layer(c,p.big,p.index,BW,BH,p.bx(),p.by());
        layer(c,p.small,p.index,SW,SH,p.sx(),p.sy());
        if(p.attached){
            float gx=p.bx()+p.gx,gy=p.by()+p.gy;
            c.clipRect(gx-12,gy-11,gx+12,gy+10);
            layer(c,p.big,p.index,BW,BH,p.bx(),p.by());
        }
        c.restoreToCount(n);
    }
    static float originX(float anchor,Pose p,float scale,boolean mirror){
        return anchor+(mirror?-(p.sx()+SW):p.sx())*scale;
    }
    static float originY(float anchor,Pose p,float scale){return anchor+p.sy()*scale;}
    static float anchorX(float origin,Pose p,float scale,boolean mirror){
        return origin-(mirror?-(p.sx()+SW):p.sx())*scale;
    }
    static float anchorY(float origin,Pose p,float scale){return origin-p.sy()*scale;}
}
