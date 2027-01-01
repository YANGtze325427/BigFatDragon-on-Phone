package cn.dafeilong.bridge;

// Integrate in physical screen pixels. All velocities and accelerations scale with density.
final class PetMotion {
    final float scale;
    float left,right,top,bottom,x,y,vx,vy;
    boolean held,sleeping;
    int bounces,landings,floorRebounds;
    String phase="idle";
    long since;
    private boolean touched;
    PetMotion(float scale){this.scale=scale;}
    static float clamp(float v,float lo,float hi){return Math.max(lo,Math.min(hi,v));}
    void limits(float l,float t,float r,float b){
        left=l;right=Math.max(l,r);top=t;bottom=Math.max(t,b);move(x,y);
    }
    void move(float a,float b){x=clamp(a,left,right);y=clamp(b,top,bottom);}
    void phase(String next,long now){if(!phase.equals(next)){phase=next;since=now;}}
    // Save fractions of the usable travel, not absolute pixels or screen dimensions.
    float xRatio(){return (x-left)/Math.max(1,right-left);}
    float yRatio(){return (y-top)/Math.max(1,bottom-top);}
    void restore(float rx,float ry,long now){
        move(left+(right-left)*clamp(rx,0,1),top+(bottom-top)*clamp(ry,0,1));
        park(now);
    }
    private void park(long now){
        held=false;sleeping=true;touched=false;vx=vy=0;
        phase("idle",now);
    }
    // Use actual event times, including the final UP. A stationary finger may generate
    // no MOVE events at all. Never reuse the velocity from an earlier part of a drag.
    static final int WINDOW_MS=100;
    private static final int COUNT=32;
    private final float[] xs=new float[COUNT],ys=new float[COUNT];
    private final long[] times=new long[COUNT];
    private int next,size;
    private void sample(long time){
        xs[next]=x;ys[next]=y;times[next]=time;
        next=(next+1)%COUNT;size=Math.min(COUNT,size+1);
    }
    void grab(long now){
        held=true;sleeping=false;touched=false;vx=vy=0;phase("lift",now);
        next=size=0;sample(now);
    }
    void drag(float a,float b,long now){
        if(!held)return;
        move(a,b);sample(now);
    }
    void release(long now){
        if(!held)return;
        int first=(next-1+COUNT)%COUNT;
        for(int k=2;k<=size;k++){
            int i=(next-k+COUNT)%COUNT;
            if(now-times[i]>WINDOW_MS)break;
            first=i;
        }
        // Ignore small finger jitter at rest and stale positions after a pause.
        float dx=x-xs[first],dy=y-ys[first];
        float dt=Math.max(8,now-times[first])/1000f;
        float distance=(float)Math.hypot(dx,dy);
        if(distance<3*scale||distance/dt<55*scale){
            park(now);return;
        }
        launch(dx/dt,dy/dt,now);
    }
    void launch(float dx,float dy,long now){
        held=sleeping=touched=false;
        float speed=(float)Math.hypot(dx,dy);
        float factor=speed<55*scale?0:Math.min(1,2300*scale/speed);
        vx=dx*factor;vy=dy*factor;
        phase(vy<-80*scale||Math.abs(vx)>370*scale&&vy<290*scale?"toss":"fall",now);
    }
    void advance(float seconds,long now){
        if(sleeping||held)return;
        float t=Math.min(.12f,seconds);
        while(t>0&&!sleeping){
            float dt=Math.min(1f/120,t);t-=dt;
            boolean resting=y>=bottom&&vy==0;
            if(!resting)vy+=2450*scale*dt;
            x+=vx*dt;y+=vy*dt;
            if(x<left||x>right){
                vx=(x<left?1:-1)*Math.abs(vx)*.39f;
                x=clamp(x,left,right);vy*=.95f;bounces++;
            }
            if(y<top){y=top;vy=Math.abs(vy)*.3f;bounces++;}
            if(!touched&&phase.equals("toss")&&vy>=Math.min(Math.abs(vx)*.56f,590*scale))phase("fall",now);
            if(y>=bottom){
                y=bottom;
                // The complete landing clip plays once, even across secondary impacts.
                if(!touched){
                    touched=true;
                    if(!resting){landings++;phase("land",now);}
                    else phase("idle",now); // Sliding along the floor is not an impact.
                }
                if(!resting){
                    if(vy>315*scale){vy*=-.32f;vx*=.8f;bounces++;floorRebounds++;}
                    else{vy=0;vx*=.7f;}
                }
            }
            vx*=Math.exp(-(y>=bottom&&vy==0?6f:.32f)*dt);
            if(y>=bottom&&vy==0&&Math.abs(vx)<10*scale){sleeping=true;vx=0;}
        }
    }
}
