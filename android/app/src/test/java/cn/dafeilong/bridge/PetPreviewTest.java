package cn.dafeilong.bridge;

import android.graphics.*;
import java.io.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;

// Synthetic wallpaper. The body, sprites and displacement field are the same as the app's.
// Set PET_PREVIEW to an output directory to export the 50 fps frames.
@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PetPreviewTest {
    static final int W=360,H=640,D=2;
    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    static Bitmap bitmap(){return Bitmap.createBitmap(W*D,H*D,Bitmap.Config.ARGB_8888);}
    void dot(Canvas c,float x,float y,float r,int col){
        paint.setColor(col);c.drawCircle(x,y,r,paint);
    }
    void icon(Canvas c,int k,int x,int y){
        int[] color={0xff268477,0xfffa985e,0xff8074ce,0xff4287d0,0xffed6e79};
        c.save();c.translate(x,y);
        paint.setColor(0x161b354b);c.drawRoundRect(-22,-19,22,25,14,14,paint);
        paint.setColor(color[k]);c.drawRoundRect(-22,-22,22,22,14,14,paint);
        paint.setColor(Color.WHITE);
        if(k==0){
            c.drawRoundRect(-13,-10,13,9,8,8,paint);c.drawRect(-8,3,-4,13,paint);
            for(int i=-1;i<=1;i++)dot(c,i*6,-1,1.6f,color[k]);
        }else if(k==1){
            for(int i=0;i<8;i++){dot(c,0,9,4.8f,0xfffff5d7);c.rotate(45);}
            dot(c,0,0,6.5f,0xffffbb46);
        }else if(k==2){
            c.drawRoundRect(-14,-10,14,10,5,5,paint);c.drawRoundRect(-6,-13,6,-6,3,3,paint);
            dot(c,0,0,7,color[k]);dot(c,0,0,4,0xffdcd3fd);
        }else if(k==3){
            c.drawRoundRect(-13,-9,13,9,3,3,paint);
            paint.setColor(color[k]);paint.setStrokeWidth(2);
            c.drawLine(-14,-9,0,1,paint);c.drawLine(14,-9,0,1,paint);
        }else{
            c.rotate(-15);c.drawRoundRect(-8,-13,8,13,6,6,paint);
            paint.setColor(color[k]);c.drawRoundRect(-6,-6,12,6,4,4,paint);
        }
        c.restore();
    }
    Bitmap scene(){
        Bitmap b=bitmap();Canvas c=new Canvas(b);c.scale(D,D);
        paint.setShader(new LinearGradient(20,0,280,630,new int[]{0xfff8ecce,0xfff7c3ab,0xffdeadc9},null,Shader.TileMode.CLAMP));
        c.drawPaint(paint);paint.setShader(null);
        dot(c,288,162,62,0x62fff9dc);
        int[] hills={0xffdf999c,0xffad8dab,0xff756e9d};
        for(int i=0;i<3;i++){
            paint.setColor(hills[i]);Path p=new Path();
            p.moveTo(0,345+i*60);p.cubicTo(133,215+i*160,196,442+i*30,360,240+i*94);
            p.lineTo(360,H);p.lineTo(0,H);p.close();c.drawPath(p,paint);
        }
        for(int i=0;i<19;i++)dot(c,12+i*67%330,134+i*91%155,i%3==0?1.8f:1,0xabfff7e3);
        paint.setColor(0x47ffffff);c.drawRoundRect(7,554,353,620,26,26,paint);
        for(int i=0;i<5;i++)icon(c,i,44+i*68,586);
        paint.setColor(0xbaffffff);c.drawRoundRect(134,630,226,633,2,2,paint);
        paint.setColor(0xff685577);paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(11);paint.setLetterSpacing(.17f);c.drawText("DAFEILONG   /   1.0",180,54,paint);
        paint.setLetterSpacing(-.025f);paint.setTextSize(29);paint.setFakeBoldText(true);
        c.drawText("Motion preview",180,91,paint);paint.setFakeBoldText(false);
        return b;
    }
    void squash(Canvas c,Bitmap base,float x,float y,float pressure){
        if(pressure==0)return;
        int l=Math.max(0,Math.round((x-7)*D)),top=Math.round((y+95)*D);
        int w=Math.min(122*D,W*D-l),h=57*D;
        Bitmap contact=Bitmap.createBitmap(base,l,top,w,h);
        int cols=BellyPatch.COLS,rows=BellyPatch.ROWS;
        float[] grid=new float[2*(cols+1)*(rows+1)];
        BellyPatch.mesh(grid,cols,rows,w,h,pressure);
        c.save();c.translate(l,top);paint.setColor(Color.WHITE);
        c.drawBitmapMesh(contact,cols,rows,grid,0,BellyPatch.ALPHA,0,paint);
        paint.setColor(Color.argb(Math.round(48*Math.max(0,pressure)),58,29,81));
        c.drawOval(w*.13f,h*.275f,w*.87f,h*.45f,paint);c.restore();contact.recycle();
    }
    // Render on a 10 ms clock so every original beat is represented exactly.
    @Test public void onePokeAtNativeTiming()throws Exception{
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        PetMotion m=new PetMotion(1);m.sleeping=true;
        String dir=System.getenv("PET_PREVIEW");
        Bitmap out=Bitmap.createBitmap(640,704,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(out);
        Paint sky=new Paint(Paint.ANTI_ALIAS_FLAG);
        sky.setShader(new LinearGradient(40,0,440,700,0xfffff0d4,0xffefc9d6,Shader.TileMode.CLAMP));
        Paint shadow=new Paint(Paint.ANTI_ALIAS_FLAG);shadow.setColor(0x248b5272);
        StringBuilder log=new StringBuilder("ms,clip,frame\n");
        Set<String> drawn=new HashSet<>();int[] seen=new int[12];
        for(int t=0;t<3000;t+=10){
            var f=art.select(m,t,t<610?0:610,false,true);
            if(t>=610&&t<2140){assertEquals("poke",art.visible);seen[f.index()]++;}
            else assertEquals("idle",art.visible);
            log.append(t).append(',').append(art.visible).append(',').append(f.index()).append('\n');
            String key=art.visible+"-"+f.index();
            if(!drawn.add(key))continue;
            c.drawPaint(sky);c.drawOval(73,624,567,660,shadow);
            c.save();c.translate(32,32);art.paint(c,f,576,624);c.restore();
            if(dir!=null)try(var s=new FileOutputStream(new File(dir,key+".png"))){
                assertTrue(out.compress(Bitmap.CompressFormat.PNG,100,s));
            }
        }
        assertArrayEquals(new int[]{9,10,7,13,8,16,14,10,17,11,14,24},seen);
        if(dir!=null)try(var s=new FileWriter(new File(dir,"poke.csv"))){s.write(log.toString());}
    }
    @Test public void scriptedPlayback()throws Exception{
        String dir=System.getenv("PET_PREVIEW");
        PetArt art=new PetArt(RuntimeEnvironment.getApplication());
        PetMotion m=new PetMotion(1);m.limits(0,0,252,465);m.move(194,465);m.sleeping=true;
        Bitmap base=scene(),out=bitmap();
        Canvas c=new Canvas(out);
        int pressed=-1000,release=-1;float oldX=0,oldY=0;
        HashSet<String> seen=new HashSet<>();
        StringBuilder log=new StringBuilder("ms,phase,clip,frame,x,y,held,resting,landings,bounces\n");
        for(int i=0;i<600;i++){
            int t=i*20;
            if(t==360||t==4380||t==6600||t==10100){
                assertTrue(m.sleeping);oldX=m.x;oldY=m.y;m.grab(t);release=t;pressed=-1;
            }
            if(m.held){
                float dt=t-release;
                if(release==360){
                    float u=.5f-.5f*(float)Math.cos(Math.PI*Math.min(1,dt/1180));
                    m.drag(oldX+(70-oldX)*u,oldY+(112-oldY)*u,t);
                    if(t==1860)m.release(t);
                }else if(release==4380){
                    float u=dt/260;u*=u;
                    m.drag(oldX+76*u,oldY+118*u,t);
                    if(t==4640){m.release(t);assertEquals("fall",m.phase);}
                }else if(release==6600){
                    if(dt<=760){
                        float u=.5f-.5f*(float)Math.cos(Math.PI*dt/760);
                        m.drag(oldX+(42-oldX)*u,oldY-34*u,t);
                    }else{
                        float u=(dt-760)/180;u*=u;
                        m.drag(42+150*u,431-163*u,t);
                    }
                    if(t==7540){m.release(t);assertEquals("toss",m.phase);}
                }else{
                    float u=.5f-.5f*(float)Math.cos(Math.PI*Math.min(1,dt/660));
                    m.drag(oldX+(189-oldX)*u,oldY-188*u,t);
                    if(t==10880)m.restore(oldX/252,oldY/465,t);
                }
            }else m.advance(.02f,t);
            if(t>=1860&&t<4380){
                assertEquals(70,m.x,.01f);assertEquals(112,m.y,.01f);
                assertTrue(m.sleeping);assertEquals(0,m.landings);
            }
            if(m.sleeping&&pressed==-1)pressed=t;
            var f=art.select(m,t,t>=2320?2320:0,t>=11100,true);
            seen.add(art.visible);
            log.append(t).append(',').append(m.phase).append(',').append(art.visible)
                .append(',').append(f.index()).append(',').append(m.x).append(',').append(m.y)
                .append(',').append(m.held).append(',').append(m.sleeping)
                .append(',').append(m.landings).append(',').append(m.bounces).append('\n');
            if(dir==null&&i%20!=0)continue;
            c.drawBitmap(base,0,0,null);
            if(pressed!=-1)squash(c,base,m.x,m.y,BellyPatch.amount(false,0,(t-pressed)/200f));
            else if(t-release<310)squash(c,base,oldX,oldY,BellyPatch.amount(true,1,(t-release)/310f));
            c.save();c.translate(Math.round(m.x*D),Math.round(m.y*D));art.paint(c,f,108*D,117*D);c.restore();
            if(m.held){
                float x=(m.x+56)*D,y=(m.y+72)*D;
                dot(c,x,y,13*D,0x4cffffff);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*D);
                dot(c,x,y,13*D,0xedffffff);paint.setStyle(Paint.Style.FILL);
            }
            if(dir!=null){
                try(var stream=new FileOutputStream(new File(dir,String.format(Locale.ROOT,"motion-%04d.png",i)))){
                    assertTrue(out.compress(Bitmap.CompressFormat.PNG,100,stream));
                }
            }
        }
        if(dir!=null)try(var s=new FileWriter(new File(dir,"motion.csv"))){s.write(log.toString());}
        assertEquals(Set.of("idle","work","poke","lift","toss","fall","land"),seen);
        assertTrue(m.sleeping);assertEquals(2,m.landings);
    }
}
