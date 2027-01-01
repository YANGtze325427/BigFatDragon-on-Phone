package cn.dafeilong.bridge;

import android.content.Context;
import android.graphics.*;
import org.json.*;
import java.io.*;
import java.util.*;

// Original PNG data. Anchors are measured from the top-left of each frame.
final class PetArt {
    static final int W=192,H=208,AX=96,AY=202;
    record Frame(Bitmap image,Rect src,int anchorX,int anchorY,int delay,int index){}
    static final class Clip {
        final Bitmap image;
        final int[] order,durations;
        final Rect[] cells;
        final int ax,ay,length;
        final boolean loop;
        Clip(Bitmap image,Rect[] cells,int[] order,int[] ms,int ax,int ay,boolean loop)throws IOException{
            this.image=image;this.cells=cells;this.order=order;durations=ms;this.ax=ax;this.ay=ay;this.loop=loop;
            if(order.length==0||order.length!=ms.length)throw new IOException("Invalid timeline");
            int sum=0;
            for(int i=0;i<order.length;i++){
                if(order[i]<0||order[i]>=cells.length||ms[i]<=0)throw new IOException("Invalid beat");
                Rect cell=cells[order[i]];
                if(cell==null||cell.left<0||cell.top<0||cell.right>image.getWidth()||cell.bottom>image.getHeight()
                    ||cell.width()!=W||cell.height()!=H)throw new IOException("Invalid frame");
                sum+=ms[i];
            }
            length=sum;
        }
        Frame at(long elapsed){
            long dt=loop?Math.max(0,elapsed)%length:Math.max(0,Math.min(elapsed,length-1));
            int step=0;
            while(dt>=durations[step])dt-=durations[step++];
            int i=order[step];
            return new Frame(image,cells[i],ax,ay,durations[step]-(int)dt,i);
        }
    }
    final Map<String,Clip> clips=new HashMap<>();
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF dst=new RectF();
    private final Map<String,Region> hit=new HashMap<>();
    private int width,height;
    String visible="idle";
    int index;
    PetArt(Context c)throws IOException{
        try{
            Bitmap base=load(c,"pet/desktop.png");
            JSONObject timing=json(c,"pet/timing.json");
            var idle=timing.getJSONObject("idle");
            clips.put("idle",new Clip(base,strip(0,6),array(idle,"frames"),array(idle,"ms"),96,196,true));
            clips.put("work",new Clip(base,strip(7,6),
                new int[]{0,1,2,3,4,5},new int[]{175,175,175,175,175,175},96,196,true));
            for(String name:List.of("poke","lift","toss","fall","land","wait")){
                String dir="dafeilong/"+name+"/";
                var meta=json(c,dir+"animation.json");
                if(!name.equals(meta.getString("id"))||meta.getInt("frameWidth")!=W||meta.getInt("frameHeight")!=H)
                    throw new IOException("Metadata mismatch "+name);
                var image=load(c,dir+meta.getString("sheet"));
                if(image.getWidth()!=meta.getInt("sheetWidth")||image.getHeight()!=meta.getInt("sheetHeight"))
                    throw new IOException("Sheet dimensions "+name);
                var frames=meta.getJSONArray("frames");
                Rect[] cells=new Rect[meta.getInt("frameCount")];
                for(int i=0;i<frames.length();i++){
                    var frame=frames.getJSONObject(i);
                    int[] a=array(frame,"srcRect");
                    cells[frame.getInt("index")]=new Rect(a[0],a[1],a[2],a[3]);
                }
                int[] anchor=array(meta,"anchorPx");
                Clip clip=new Clip(image,cells,array(meta,"order"),array(meta,"durationsMs"),
                    anchor[0],anchor[1],meta.getBoolean("loop"));
                if(clip.length!=meta.getInt("durationMs"))throw new IOException("Duration mismatch "+name);
                clips.put(name.equals("wait")?"waiting":name,clip);
            }
        }catch(JSONException e){throw new IOException(e);}
    }
    private static int[] array(JSONObject src,String name)throws JSONException{
        var values=src.getJSONArray(name);int[] out=new int[values.length()];
        for(int i=0;i<out.length;i++)out[i]=values.getInt(i);
        return out;
    }
    private static Rect[] strip(int row,int count){
        Rect[] cells=new Rect[count];
        for(int i=0;i<count;i++)cells[i]=new Rect(i*W,row*H,(i+1)*W,(row+1)*H);
        return cells;
    }
    private static Bitmap load(Context c,String file)throws IOException{
        try(var stream=c.getAssets().open(file)){
            Bitmap b=BitmapFactory.decodeStream(stream);
            if(b==null)throw new IOException(file);
            return b;
        }
    }
    private static JSONObject json(Context c,String file)throws IOException,JSONException{
        try(var r=new BufferedReader(new InputStreamReader(c.getAssets().open(file),"UTF-8"))){
            StringBuilder b=new StringBuilder();String line;
            while((line=r.readLine())!=null)b.append(line);
            return new JSONObject(b.toString());
        }
    }
    // Finish the one-shot impact first. A tap during its tail still starts with frame zero.
    long pokeStart(PetMotion m,long now){
        return m.phase.equals("land")?Math.max(now,m.since+clips.get("land").length):now;
    }
    Frame select(PetMotion m,long now,long poke,boolean busy,boolean connected){
        long dt=Math.max(0,now-m.since);
        if(m.phase.equals("land")&&m.sleeping&&dt>=clips.get("land").length)m.phase("idle",now);
        if(!m.phase.equals("idle"))visible=m.phase;
        else if(poke>0&&now>=poke&&now-poke<clips.get("poke").length){
            visible="poke";dt=now-poke;
        }else{
            visible=!connected?"waiting":busy?"work":"idle";
            dt=poke>0?Math.max(0,now-poke-clips.get("poke").length):now;
        }
        Frame f=clips.get(visible).at(dt);index=f.index;
        return f;
    }
    private void origin(Frame f,int w,int h){
        float x=(AX-f.anchorX)*w/(float)W,y=(AY-f.anchorY)*h/(float)H;
        dst.set(x,y,x+w,y+h);
    }
    void paint(Canvas canvas,Frame f,int w,int h){
        origin(f,w,h);canvas.drawBitmap(f.image,f.src,dst,ink);
    }
    Region outline(Frame f,int w,int h){
        if(width!=w||height!=h){hit.clear();width=w;height=h;}
        String key=visible+":"+f.index;
        Region cached=hit.get(key);if(cached!=null)return cached;
        int[] pixels=new int[W*H];
        f.image.getPixels(pixels,0,W,f.src.left,f.src.top,W,H);
        Region area=new Region();
        for(int y=0;y<H;y++){
            int row=y+AY-f.anchorY;
            int x=0;
            while(x<W){
                while(x<W&&Color.alpha(pixels[y*W+x])<48)x++;
                int l=x;
                while(x<W&&Color.alpha(pixels[y*W+x])>=48)x++;
                if(x>l)area.op((l+AX-f.anchorX)*w/W,row*h/H,(x+AX-f.anchorX)*w/W,(row+1)*h/H,Region.Op.UNION);
            }
        }
        area.op(0,0,w,h,Region.Op.INTERSECT);hit.put(key,area);return area;
    }
}
