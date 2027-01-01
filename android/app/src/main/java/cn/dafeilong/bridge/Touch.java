package cn.dafeilong.bridge;

// Adapted from MCP-Phone-Use ControlService.kt and SensitiveApps.kt (MIT,
// Nicolas Laval, 2026, see assets/MCP-Phone-Use-LICENSE.txt), and TouchLab LabGestureService.
import android.accessibilityservice.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class Touch extends AccessibilityService {
    static volatile Touch active;
    @Override protected void onServiceConnected(){
        active=this;
        if(!Bridge.running&&Binding.active(this))Upgrade.resume(this,false);
        DesktopPet.sync();
        android.util.Log.i("DafeilongBridge","Accessibility bound");
    }
    static boolean disabled(Context context){
        try{
            String list=android.provider.Settings.Secure.getString(context.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if(list==null)return true;
            ComponentName service=new ComponentName(context,Touch.class);
            for(String name:list.split(":"))
                if(service.equals(ComponentName.unflattenFromString(name)))return false;
            return true;
        }catch(SecurityException e){
            android.util.Log.w("DafeilongBridge","Accessibility setting unavailable",e);
            return false;
        }
    }
    @Override public boolean onUnbind(Intent i){unbind();return super.onUnbind(i);}
    private void unbind(){
        if(active!=this)return;
        active=null;
        DesktopPet.sync();
        boolean revoked=disabled(this);
        android.util.Log.i("DafeilongBridge","Accessibility unbound, disabled="+revoked);
        if(revoked){Binding.revoke(this);Bridge.stop("已关闭无障碍服务");}
    }
    @Override public void onDestroy(){unbind();super.onDestroy();}
    private final Object changed=new Object();
    private long lastChange;
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        DesktopPet.changed(event);
        DotBubble.event(this,event);
        if(event.getPackageName()!=null)DotLauncher.onWindow(this,event.getPackageName());
        synchronized(changed){lastChange=SystemClock.uptimeMillis();changed.notifyAll();}
    }
    void waitForChange(int timeout)throws InterruptedException{
        synchronized(changed){changed.wait(timeout);}
    }
    void settle(int quietMs)throws InterruptedException{
        synchronized(changed){
            long deadline=SystemClock.uptimeMillis()+700;
            for(;;){
                long now=SystemClock.uptimeMillis();
                long remaining=Math.min(deadline-now,quietMs-(now-lastChange));
                if(remaining<=0)break;
                changed.wait(remaining);
            }
        }
        if(Build.VERSION.SDK_INT>=33)clearCache();
    }
    @Override public void onInterrupt(){if(active==this)DesktopPet.windowSignal();}

    static final class Refusal extends Exception {Refusal(String why){super(why);}}
    record Page(String pkg,int window,Rect bounds,List<Rect> overlays,JSONArray nodes,Geometry geo,Viewport view){
        Page(String pkg,int window,Rect bounds,List<Rect> overlays,JSONArray nodes,Geometry geo){
            this(pkg,window,bounds,overlays,nodes,geo,null);
        }
        boolean same(Page p){return p!=null&&window==p.window&&pkg.equals(p.pkg)&&geo.equals(p.geo)&&bounds.equals(p.bounds);}
        boolean sameSurface(Page p){
            return same(p)&&new HashSet<>(overlays).equals(new HashSet<>(p.overlays));
        }
        boolean entering(){
            if(view==null||view.windowBounds.isEmpty())return !coversDisplay(bounds,geo);
            Rect frame=view.windowBounds;
            return (frame.width()>=geo.width()&&(frame.left>0||frame.right<geo.width()))
                || (frame.height()>=geo.height()&&(frame.top>0||frame.bottom<geo.height()));
        }
        // Coordinates are always display pixels. The current window and current
        // grant are resolved for each action; frame is only a pagination cursor.
        void check(int x,int y)throws Refusal{
            if(!bounds.contains(x,y))throw new Refusal("OUTSIDE_APP");
            for(Rect r:overlays)if(r.contains(x,y))throw new Refusal("OVERLAY");
        }
    }
    private Display display(int id)throws Refusal{
        Display d=getSystemService(android.hardware.display.DisplayManager.class).getDisplay(id);
        if(d==null||!d.isValid())throw new Refusal("DISPLAY_UNAVAILABLE");
        return d;
    }
    String captureDisplay(int displayId,Page page,boolean png,int quality)throws Exception{
        try{return snapshot(displayId,page,png,quality);}
        catch(Refusal e){
            if(!e.getMessage().equals("DISPLAY_CAPTURE_"+ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT))throw e;
            // Only a platform rate limit warrants spacing the next read. Never
            // retry the gesture, and recheck that the original surface is current.
            Thread.sleep(400);
            if(active!=this||!getSystemService(PowerManager.class).isInteractive()
                    ||getSystemService(android.app.KeyguardManager.class).isKeyguardLocked())
                throw new Refusal("SCREEN_PAUSED");
            if(!read(AppScope.current(this),false,displayId,false).sameSurface(page))throw new Refusal("WINDOW_CHANGED");
            return snapshot(displayId,page,png,quality);
        }
    }
    private String snapshot(int displayId,Page page,boolean png,int quality)throws Exception{
        CompletableFuture<ScreenshotResult> ready=new CompletableFuture<>();
        takeScreenshot(displayId,getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onFailure(int code){ready.completeExceptionally(new Refusal("DISPLAY_CAPTURE_"+code));}
            @Override public void onSuccess(ScreenshotResult result){
                if(!ready.complete(result))result.getHardwareBuffer().close();
            }
        });
        ScreenshotResult result;
        try{result=ready.get(4,TimeUnit.SECONDS);}
        catch(ExecutionException e){throw (Refusal)e.getCause();}
        catch(TimeoutException|InterruptedException e){
            if(!ready.cancel(false))ready.thenAccept(late->late.getHardwareBuffer().close());
            if(e instanceof InterruptedException)throw e;
            throw new Refusal("FRAME_TIMEOUT");
        }
        try(var buffer=result.getHardwareBuffer()){
            Bitmap bitmap=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
            if(bitmap==null)throw new Refusal("PIXEL_FORMAT");
            if(bitmap.getWidth()!=page.geo().width()||bitmap.getHeight()!=page.geo().height()){
                bitmap.recycle();throw new Refusal("WINDOW_CHANGED");
            }
            Bitmap software=bitmap.copy(Bitmap.Config.ARGB_8888,true);
            bitmap.recycle();
            try{return Projection.encode(software,page,png,quality);}
            finally{software.recycle();}
        }
    }
    static boolean coversDisplay(Rect b,Geometry g){
        return b.width()>=g.width()*0.9 && b.height()>=g.height()*0.9;
    }
    Page read(Set<String> allowed,boolean collect,int displayId,boolean chosenContent)throws Exception{
        Geometry g=Geometry.current(display(displayId));
        List<AccessibilityWindowInfo> windows=displayId==0?getWindows():getWindowsOnAllDisplays().get(displayId,List.of());
        AccessibilityNodeInfo root=null;
        for(var w:windows)if(w.isActive()||w.isFocused()){root=w.getRoot();if(root!=null)break;}
        if(root==null&&displayId==0)root=getRootInActiveWindow();
        if(root==null)for(var w:windows)if(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION){
            root=w.getRoot();if(root!=null)break;
        }
        boolean all=allowed instanceof AppScope.All;
        if(all&&(root==null||root.getPackageName()==null))
            return new Page("",-1,new Rect(0,0,g.width(),g.height()),List.of(),new JSONArray(),g);
        if(root==null||root.getPackageName()==null)throw new Refusal("NO_ACCESSIBLE_WINDOW");
        String pkg=root.getPackageName().toString();
        if(!all&&allowed.isEmpty())throw new Refusal("EMPTY_SCOPE");
        if(!AppScope.permits(allowed,pkg))throw new Refusal("OUTSIDE_SCOPE");
        List<Rect> overlays=new ArrayList<>();
        Rect area=new Rect(); boolean found=false;
        int layer=Integer.MIN_VALUE;
        Map<Integer,Rect> otherApps=new HashMap<>();
        if(all){
            area.set(0,0,g.width(),g.height());
            found=true;
        }else for(AccessibilityWindowInfo w:windows){
            Rect b=new Rect();w.getBoundsInScreen(b);
            if(w.getDisplayId()!=displayId || b.isEmpty())continue;
            if(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION){
                if(w.getId()==root.getWindowId()){area.set(b);found=true;layer=w.getLayer();}
                else {
                    var other=w.getRoot();
                    if(other==null || !pkg.contentEquals(String.valueOf(other.getPackageName())))otherApps.put(w.getLayer(),b);
                }
            }else{
                // The animated duo is a non-touchable view owned by this service.
                // It stays attached across the taps of a continuous sequence.
                if(w.getType()==AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY&&
                    DuoOverlay.TITLE.contentEquals(String.valueOf(w.getTitle())))continue;
                if(w.getType()!=AccessibilityWindowInfo.TYPE_INPUT_METHOD && coversDisplay(b,g))
                    throw new Refusal("SYSTEM_OVERLAY");
                overlays.add(b);
            }
        }
        if(!found)throw new Refusal("NO_VISIBLE_APP");
        for(var entry:otherApps.entrySet()){
            Rect b=entry.getValue();
            if(entry.getKey()>layer&&Rect.intersects(area,b)){
                if(b.contains(area))throw new Refusal("MULTIPLE_APPS");
                overlays.add(b);
            }
        }
        Viewport view=collect?new Viewport(root,g,area):null;
        if(collect){
            for(var w:windows)if(w.getId()==root.getWindowId()){w.getBoundsInScreen(view.windowBounds);break;}
            if(all&&!chosenContent){
                // Include visible split-screen and IME controls in screen coordinates.
                // Start with the active window so the first batch stays useful.
                for(var w:windows)if(w.getId()!=root.getWindowId()&&w.getDisplayId()==displayId){
                    Rect b=new Rect();w.getBoundsInScreen(b);
                    if(!b.intersect(area))continue;
                    var extra=w.getRoot();
                    if(extra!=null&&extra.isVisibleToUser())view.todo.addLast(new Viewport.Branch(extra));
                }
            }
            var focus=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if(focus!=null&&focus.refresh()&&focus.getWindowId()==root.getWindowId()&&focus.isEditable())view.add(focus);
            view.advance(false);
        }
        return new Page(pkg,root.getWindowId(),area,overlays,collect?view.nodes:new JSONArray(),g,view);
    }
    // Keep the unvisited child indices with this frame. No recursion, and no
    // allocation proportional to the width of a virtual accessibility tree.
    static final class Viewport {
        final Geometry g;
        final Rect area;
        final Rect windowBounds=new Rect();
        final JSONArray nodes=new JSONArray();
        final List<Rect> mask=new ArrayList<>();
        private final ArrayDeque<Branch> todo=new ArrayDeque<>();
        private static final class Branch{
            final AccessibilityNodeInfo node;
            int next=-1;
            Branch(AccessibilityNodeInfo n){node=n;}
        }
        int visited;
        Viewport(AccessibilityNodeInfo root,Geometry geo,Rect bounds){
            g=geo;area=bounds;todo.push(new Branch(root));
        }
        boolean more(){return !todo.isEmpty();}
        private String textOf(CharSequence s){return s==null?"":s.toString();}
        void add(AccessibilityNodeInfo node)throws JSONException{
            Rect r=new Rect();node.getBoundsInScreen(r);
            if(!r.intersect(area))return;
            if(node.isPassword()&&!mask.contains(r))mask.add(r);
            CharSequence value=node.isPassword()?null:node.getText();
            String text=node.isPassword()?"":textOf(value==null?node.getContentDescription():value);
            if(!text.isEmpty()||node.isClickable()||node.isEditable()||node.isScrollable()||node.isCheckable()){
                if(node.isFocused()&&node.isEditable()&&nodes.length()>0&&nodes.optJSONObject(0).optBoolean("focused")
                    &&nodes.optJSONObject(0).optBoolean("editable"))return;
                JSONObject item=new JSONObject().put("text",text).put("class",textOf(node.getClassName()))
                    .put("id",textOf(node.getViewIdResourceName())).put("clickable",node.isClickable())
                    .put("enabled",node.isEnabled()).put("checked",node.isCheckable()?Boolean.valueOf(node.isChecked()):null)
                    .put("editable",node.isEditable()).put("focused",node.isFocused()).put("scrollable",node.isScrollable())
                    .put("bounds",new JSONArray().put(g.left(r.left)).put(g.top(r.top)).put(g.left(r.right)).put(g.top(r.bottom)));
                item.put("window",node.getWindowId()).put("pkg",textOf(node.getPackageName()));
                if(node.isPassword())item.put("password",true);
                nodes.put(item);
            }
        }
        void advance()throws JSONException{advance(true);}
        void advance(boolean complete)throws JSONException{
            // Return a first viewport promptly, then let clients drain the rest
            // in one request without holding up the first image or any gesture.
            long start=SystemClock.uptimeMillis();
            while(!todo.isEmpty()){
                if(!complete&&visited>0&&SystemClock.uptimeMillis()-start>=250)break;
                Branch b=todo.peek();
                if(b.next<0){
                    visited++;
                    b.next=0;
                    if(!b.node.isVisibleToUser()&&b.node.getChildCount()==0){todo.pop();continue;}
                    if(b.node.isVisibleToUser())add(b.node);
                    if(b.node.isPassword()){todo.pop();continue;}
                }
                if(b.next>=b.node.getChildCount()){todo.pop();continue;}
                var child=Build.VERSION.SDK_INT<33?b.node.getChild(b.next++):b.node.getChild(b.next++,AccessibilityNodeInfo.FLAG_PREFETCH_SIBLINGS
                    |AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID);
                if(child!=null)todo.push(new Branch(child));
            }
        }
        void output(JSONObject out,int from)throws JSONException{
            JSONArray batch=new JSONArray();
            for(int i=from;i<nodes.length();i++)batch.put(nodes.get(i));
            out.put("nodes",batch).put("nodeOffset",from).put("visited",visited)
                .put("truncated",more()).put("masked",mask.size());
            if(more())out.put("truncation","viewport");
        }
    }
    // An OEM can block startActivity inside a synchronous Binder call. Keep a
    // single in-flight launch, never submit the same intent again on timeout.
    private final java.util.concurrent.atomic.AtomicBoolean launching=new java.util.concurrent.atomic.AtomicBoolean();
    boolean launching(){return launching.get();}
    String launch(String pkg,String panel,Set<String> allowed,int displayId,
                  java.util.function.BooleanSupplier current)throws Exception{
        return sendLaunch(()->{
            Intent i=AppScope.launchIntent(getPackageManager(),pkg,panel,allowed);
            if(!current.getAsBoolean()||Thread.currentThread().isInterrupted()||active!=this)
                throw new Refusal("TRANSPORT_CHANGED");
            if(displayId==0)startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle());
            return "launch_requested";
        },4200);
    }
    String sendLaunch(Callable<String> request,long waitMs)throws Exception{
        if(!launching.compareAndSet(false,true))throw new Refusal("LAUNCH_IN_PROGRESS");
        var task=new FutureTask<>(request);
        Thread thread=new Thread(()->{try{task.run();}finally{launching.set(false);}},"dafeilong-launch");
        try{thread.start();}catch(RuntimeException failure){launching.set(false);throw failure;}
        try{return task.get(waitMs,TimeUnit.MILLISECONDS);}
        catch(TimeoutException e){task.cancel(true);return "launch_pending";}
        catch(InterruptedException e){task.cancel(true);throw e;}
        catch(ExecutionException e){
            if(e.getCause() instanceof Exception ex)throw ex;
            throw e;
        }
    }
    AccessibilityNodeInfo focusedInput(Page page,int displayId){
        var windows=displayId==0?getWindows():getWindowsOnAllDisplays().get(displayId,List.of());
        for(var w:windows)if(w.getId()==page.window()){
            var root=w.getRoot();
            if(root!=null){
                var input=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if(input!=null)return input;
            }
        }
        var focus=findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return focus!=null&&focus.getWindowId()==page.window()?focus:null;
    }
    static boolean independentNavigation(String op,Set<String> allowed){
        // Back is a device navigation key, including for a migrated selection
        // that predates the "all" flag. Readback always checks the current scope.
        if(op.equals("back"))return allowed instanceof AppScope.All||!allowed.isEmpty();
        return allowed instanceof AppScope.All&&globalAction(op)!=0;
    }
    private static int globalAction(String op){
        return switch(op){
            case "back" -> GLOBAL_ACTION_BACK;
            case "home" -> GLOBAL_ACTION_HOME;
            case "recents" -> GLOBAL_ACTION_RECENTS;
            case "notifications" -> GLOBAL_ACTION_NOTIFICATIONS;
            case "quickSettings" -> GLOBAL_ACTION_QUICK_SETTINGS;
            default -> 0;
        };
    }
    String navigate(String op)throws Refusal{
        int action=globalAction(op);
        if(action==0)throw new Refusal("UNKNOWN_OP");
        return performGlobalAction(action)?op+"_accepted":"rejected";
    }
    String act(JSONObject q,Page p)throws Exception {
        return act(q,p,()->true);
    }
    String act(JSONObject q,Page p,java.util.function.BooleanSupplier valid)throws Exception {
        String op=q.getString("op");
        if(globalAction(op)!=0)return navigate(op);
        if(op.equals("text")){
            var focused=focusedInput(p,q.optInt("display",0));
            if(focused==null||!focused.isFocused()||!focused.isEditable())
                throw new Refusal("FOCUS_EDITABLE_FIRST");
            String value=q.getString("text");
            String mode=q.optString("mode","replace");
            if(!mode.equals("replace")){
                String old=focused.isPassword()?null:String.valueOf(focused.getText()==null?"":focused.getText());
                if(old==null)throw new Refusal("PASSWORD_REPLACE_ONLY");
                if(mode.equals("append"))value=old+value;
                else if(mode.equals("insert")){
                    int a=focused.getTextSelectionStart(),b=focused.getTextSelectionEnd();
                    if(a<0||b<0)a=b=old.length();
                    value=old.substring(0,Math.min(a,b))+value+old.substring(Math.max(a,b));
                }else throw new Refusal("BAD_ARGUMENT");
            }
            Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
            if(!focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))return "rejected";
            if(focused.isPassword())return "private_text_accepted";
            q.put("expected",value);
            return "text_accepted";
        }
        if(op.equals("taps"))return tapSequence(q,p,valid);
        var builder=new GestureDescription.Builder().setDisplayId(q.optInt("display",0));
        Path visual=null;
        float x0=0,y0=0,xe=0,ye=0;
        long ms=0;
        if(op.equals("gesture")){
            JSONArray fingers=q.getJSONArray("strokes");
            for(int i=0;i<fingers.length();i++){
                JSONObject finger=fingers.getJSONObject(i);
                JSONArray points=finger.getJSONArray("points");
                Path path=new Path();
                for(int k=0;k<points.length();k++){
                    JSONArray pt=points.getJSONArray(k);
                    int x=p.geo.x(pt.getInt(0)),y=p.geo.y(pt.getInt(1));
                    p.check(x,y);
                    if(k==0){path.moveTo(x,y);x0=x;y0=y;}else path.lineTo(x,y);
                    xe=x;ye=y;
                }
                long start=finger.optLong("start",0),duration=finger.getLong("ms");
                builder.addStroke(new GestureDescription.StrokeDescription(path,start,duration));
                if(fingers.length()==1&&start==0)visual=path;
                ms=Math.max(ms,start+duration);
            }
        }else{
            if(!Set.of("tap","hold","swipe").contains(op))throw new Refusal("UNKNOWN_OP");
            int x=p.geo.x(q.getInt("x")),y=p.geo.y(q.getInt("y"));
            p.check(x,y);
            Path path=new Path();path.moveTo(x,y);
            x0=xe=x;y0=ye=y;visual=path;
            ms=q.optLong("ms",op.equals("hold")?ViewConfiguration.getLongPressTimeout()+100L:op.equals("swipe")?450:70);
            if(op.equals("swipe")){
                int x2=p.geo.x(q.getInt("x2")),y2=p.geo.y(q.getInt("y2"));
                p.check(x2,y2);path.lineTo(x2,y2);
                xe=x2;ye=y2;
            }
            builder.addStroke(new GestureDescription.StrokeDescription(path,0,ms));
        }
        GestureDescription gesture=builder.build();
        CompletableFuture<String> result=new CompletableFuture<>();
        DuoOverlay animation=visual!=null&&q.optInt("display",0)==0?
            DuoOverlay.prepare(this,visual,x0,y0,xe,ye,ms):null;
        try{
            if(!valid.getAsBoolean()||active!=this)throw new Refusal("TRANSPORT_CHANGED");
            if(animation!=null){
                if(!DesktopPet.awake(this))throw new Refusal("SCREEN_PAUSED");
                animation.begin();
            }
            if(!dispatchGesture(gesture,new GestureResultCallback(){
                @Override public void onCompleted(GestureDescription d){result.complete("gesture_completed");}
                @Override public void onCancelled(GestureDescription d){result.complete("cancelled");}
            },new Handler(Looper.getMainLooper()))){
                if(animation!=null)animation.finish(false);
                return "rejected";
            }
            String feedback;
            try{feedback=result.get(ms+2000L,TimeUnit.MILLISECONDS);}
            catch(TimeoutException e){feedback="gesture_unknown";}
            if(visual!=null&&q.optInt("display",0)==0&&feedback.equals("gesture_completed"))
                DuoOverlay.remember(xe,ye,p.geo.width(),p.geo.height());
            if(animation!=null)animation.finish(feedback.equals("gesture_completed"));
            return feedback;
        }finally{if(animation!=null)animation.cancel();}
    }
    // A batch of known touch points keeps the same grip. Dispatch each real
    // tap only when the small dragon reaches its point; observe once at the end.
    String tapSequence(JSONObject q,Page initial,java.util.function.BooleanSupplier valid)throws Exception{
        JSONArray points=q.getJSONArray("points");
        if(points.length()==0)throw new Refusal("BAD_ARGUMENT");
        int displayId=q.optInt("display",0);
        long ms=q.optLong("ms",70);
        if(ms<=0||ms>GestureDescription.getMaxGestureDuration())throw new Refusal("BAD_ARGUMENT");
        ArrayList<Point> coords=new ArrayList<>();
        for(int n=0;n<points.length();n++){
            JSONArray pt=points.getJSONArray(n);
            if(pt.length()!=2)throw new Refusal("BAD_ARGUMENT");
            int x=initial.geo.x(pt.getInt(0)),y=initial.geo.y(pt.getInt(1));
            initial.check(x,y);coords.add(new Point(x,y));
        }
        Point first=coords.get(0);Path line=new Path();line.moveTo(first.x,first.y);
        DuoOverlay animation=displayId==0?DuoOverlay.prepare(this,line,first.x,first.y,first.x,first.y,ms):null;
        if(animation!=null)animation.startSequence(coords.size());
        DuoOverlay.sequenceCompleted(0);
        int completed=0;
        String feedback="gesture_completed";
        q.put("sequenceCompleted",0).put("sequenceTotal",coords.size());
        try{
            for(Point pt:coords){
                if(!valid.getAsBoolean()||active!=this)throw new Refusal("TRANSPORT_CHANGED");
                if(!DesktopPet.awake(this))throw new Refusal("SCREEN_PAUSED");
                Page current=read(AppScope.current(this),false,displayId,false);
                if(!current.geo.equals(initial.geo))throw new Refusal("WINDOW_CHANGED");
                current.check(pt.x,pt.y);
                if(animation!=null&&completed>0&&!animation.advanceTap(pt.x,pt.y,completed+1)){
                    animation=null;
                }
                if(!valid.getAsBoolean()||active!=this)throw new Refusal("TRANSPORT_CHANGED");
                if(animation!=null)animation.begin();
                Path path=new Path();path.moveTo(pt.x,pt.y);
                var gesture=new GestureDescription.Builder().setDisplayId(displayId)
                    .addStroke(new GestureDescription.StrokeDescription(path,0,ms)).build();
                var result=new CompletableFuture<String>();
                if(!dispatchGesture(gesture,new GestureResultCallback(){
                    @Override public void onCompleted(GestureDescription d){result.complete("gesture_completed");}
                    @Override public void onCancelled(GestureDescription d){result.complete("cancelled");}
                },new Handler(Looper.getMainLooper()))){feedback="rejected";break;}
                try{feedback=result.get(ms+2000L,TimeUnit.MILLISECONDS);}
                catch(TimeoutException e){feedback="gesture_unknown";}
                if(!feedback.equals("gesture_completed"))break;
                completed++;q.put("sequenceCompleted",completed);
                DuoOverlay.sequenceCompleted(completed);
                if(displayId==0)DuoOverlay.remember(pt.x,pt.y,initial.geo.width(),initial.geo.height());
            }
            if(animation!=null)animation.finish(completed==coords.size());
            return feedback;
        }finally{if(animation!=null)animation.cancel();}
    }

}
