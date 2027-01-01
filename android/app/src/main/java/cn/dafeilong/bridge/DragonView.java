package cn.dafeilong.bridge;

import android.content.Context;
import android.graphics.drawable.AnimationDrawable;
import android.widget.ImageView;

/** The three original dragon animations reflect the live connection lifecycle. */
final class DragonView {
    final ImageView image;
    enum State { IDLE, CONNECTING, WORKING }
    private static final int[][] FRAMES={
        {R.drawable.dragon_idle_1,R.drawable.dragon_idle_2,R.drawable.dragon_idle_3,
         R.drawable.dragon_idle_4,R.drawable.dragon_idle_5,R.drawable.dragon_idle_6},
        {R.drawable.dragon_connecting_1,R.drawable.dragon_connecting_2,R.drawable.dragon_connecting_3,
         R.drawable.dragon_connecting_4,R.drawable.dragon_connecting_5,R.drawable.dragon_connecting_6},
        {R.drawable.dragon_running_1,R.drawable.dragon_running_2,R.drawable.dragon_running_3,
         R.drawable.dragon_running_4,R.drawable.dragon_running_5,R.drawable.dragon_running_6}
    };
    private State state;
    private AnimationDrawable animation;
    private boolean resumed;

    DragonView(Context context){
        image=new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
        render(State.IDLE);
    }
    static State stateFor(boolean running,boolean pending,boolean touchReady,boolean paired){
        if (!running) return pending?State.CONNECTING:State.IDLE;
        return touchReady&&paired?State.WORKING:State.CONNECTING;
    }
    void render(State next){
        if (state==next) return;
        if(animation!=null)animation.stop();
        state=next;
        android.util.Log.i("DafeilongBridge","Dragon state "+state);
        animation=new AnimationDrawable();animation.setOneShot(false);
        for(int resource:FRAMES[next.ordinal()])animation.addFrame(image.getContext().getDrawable(resource),175);
        image.setImageDrawable(animation);
        if(resumed)animation.start();
    }
    void resumeAnimation(){resumed=true;if(animation!=null)animation.start();}
    void pauseAnimation(){resumed=false;if(animation!=null)animation.stop();}
}
