package cn.dafeilong.bridge;

import android.graphics.Point;
import android.view.Display;

// Coordinates always refer to the JPEG as returned, in its current orientation.
record Geometry(int width,int height,int rotation,int w,int h) {
    static Geometry of(int x,int y,int r){
        return new Geometry(x,y,r,x,y);
    }
    static Geometry current(Display display){
        Point p=new Point();display.getRealSize(p);return of(p.x,p.y,display.getRotation());
    }
    static int map(int v,int size,int target){
        if(v<0||v>=size)throw new IllegalArgumentException("OUT_OF_BOUNDS");
        return Math.round(v*(target-1f)/Math.max(1,size-1));
    }
    int x(int pixel){return map(pixel,w,width);}
    int y(int pixel){return map(pixel,h,height);}
    int left(int x){return Math.max(0,Math.min(w,(int)Math.floor(x*(double)w/width)));}
    int top(int y){return Math.max(0,Math.min(h,(int)Math.floor(y*(double)h/height)));}
}
