package cn.dafeilong.bridge;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.projection.*;
import android.net.*;
import android.os.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.*;

public final class Bridge extends Service implements Wire.Host {
    static volatile boolean running,paired;
    private static volatile Bridge instance;
    static void stop(String reason){
        Bridge b=instance;
        if(b!=null)b.end(reason);
    }
    static volatile String status="未连接";
    private static final String CHANNEL="bridge.session";
    private final Handler main=new Handler(Looper.getMainLooper());
    private Wire wire;
    private Projection capture;
    static final String RESUME="cn.dafeilong.bridge.RESUME";
    static final String ASSIST="cn.dafeilong.bridge.ASSIST";
    private boolean userChoice,assist,restored,watchingScreen;
    private String origin;
    private volatile int screenEpoch;
    private int previousEpoch;
    private volatile long taskRemovedAt;
    private ApplicationExitInfo previousExit;
    private final BroadcastReceiver screen=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent i){
            if(closed)return;
            boolean off=Intent.ACTION_SCREEN_OFF.equals(i.getAction());
            if(off)screenEpoch++;
            DesktopPet.screen(off);
            if(!off&&wire!=null)wire.resumeLink();
            android.util.Log.i("DafeilongBridge",i.getAction()+" paused="+paused()+" generation="+(wire==null?0:wire.connections()));
        }
    };
    private ConnectivityManager.NetworkCallback changes;
    private void watchNetwork(){
        var cm=getSystemService(ConnectivityManager.class);
        changes=new ConnectivityManager.NetworkCallback(){
            private Network last=cm.getActiveNetwork();
            @Override public void onAvailable(Network network){
                Network previous=last;last=network;
                if(!closed&&!network.equals(previous))wire.networkChanged();
            }
            @Override public void onLost(Network network){
                if(network.equals(last))last=null;
            }
        };
        cm.registerDefaultNetworkCallback(changes,main);
    }
    private volatile boolean closed;
    private String last="";
    private Touch.Page previous;
    private int generation,previousDisplay;
    private final java.util.concurrent.atomic.AtomicReference<String> reason=new java.util.concurrent.atomic.AtomicReference<>();
    private final android.database.ContentObserver access=new android.database.ContentObserver(main){
        @Override public void onChange(boolean selfChange){
            if(!closed&&Touch.disabled(Bridge.this))end("已关闭无障碍服务");
        }
    };
    private boolean observing;
    @Override public void onTaskRemoved(Intent root){
        taskRemovedAt=System.currentTimeMillis();
        android.util.Log.i("DafeilongBridge","Task removed, service active="+running);
    }
    @Override public IBinder onBind(Intent i){return null;}
    private Notification notice(String detail){
        var back=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).setAction(Intent.ACTION_APPLICATION_PREFERENCES),PendingIntent.FLAG_IMMUTABLE);
        var stop=PendingIntent.getService(this,1,new Intent(this,Bridge.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        var builder=new Notification.Builder(this,CHANNEL).setContentTitle(assist?"手机大肥龙 · 远程协助中":"手机大肥龙 · 屏幕共享中")
            .setContentText(detail).setSmallIcon(android.R.drawable.ic_menu_camera).setContentIntent(back)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,"立即停止",stop).build());
        if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return builder.build();
    }
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i!=null&&"stop".equals(i.getAction())){
            end("通知已停止共享");return START_NOT_STICKY;
        }
        if(running){DesktopPet.sync();return assist?START_STICKY:START_NOT_STICKY;}
        restored=i==null||RESUME.equals(i.getAction());
        assist=restored||ASSIST.equals(i.getAction());
        try{
            var nm=getSystemService(NotificationManager.class);
            Attention.channel(this);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"共享与操作",NotificationManager.IMPORTANCE_LOW));
            instance=this;status="正在连接中继";running=true;paired=false;
            int type=assist?(Build.VERSION.SDK_INT>=34?ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE:0)
                :ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            startForeground(310,notice(status),type);
            try{
                var history=getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(getPackageName(),0,1);
                if(!history.isEmpty())previousExit=history.get(0);
            }catch(RuntimeException e){android.util.Log.w("DafeilongBridge","Exit history unavailable",e);}
            if(restored&&!Binding.resumeAllowed(this,i!=null&&i.getBooleanExtra("update",false)))
                throw new Touch.Refusal("已停止远程协助");
            IntentFilter monitor=new IntentFilter(Intent.ACTION_SCREEN_OFF);
            monitor.addAction(Intent.ACTION_SCREEN_ON);monitor.addAction(Intent.ACTION_USER_PRESENT);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(screen,monitor,Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screen,monitor);
            watchingScreen=true;
            getContentResolver().registerContentObserver(android.provider.Settings.Secure.getUriFor(
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),false,access);
            observing=true;
            if(Touch.active==null&&Touch.disabled(this))throw new Touch.Refusal("请先开启无障碍服务");
            origin=Vault.origin(getSharedPreferences("device",0).getString("origin",""));
            String key=Vault.configure(this,origin,"");
            String controller=Binding.check(origin,key,BuildConfig.CONTROLLER_DIGEST,BuildConfig.DEVICE_BINDING);
            if(assist){
                if(!restored)Binding.start(this);
            }else{
                Binding.revoke(this);
                userChoice=i.getBooleanExtra("choose",false);
                Intent data=Build.VERSION.SDK_INT>=33?i.getParcelableExtra("consent",Intent.class):i.getParcelableExtra("consent");
                MediaProjection p=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,data);
                try{
                    capture=new Projection(p,Geometry.current(getSystemService(android.hardware.display.DisplayManager.class).getDisplay(0)),
                        getResources().getDisplayMetrics().densityDpi,userChoice,()->{
                            // onStop supplies no cause. Record the state at callback time only.
                            String event="系统投屏结束 · "+(paused()?"回调时熄屏或锁定":"回调时屏幕可用");
                            getSharedPreferences("lifecycle",0).edit().putString("projectionStop",event)
                                .putLong("projectionStopAt",System.currentTimeMillis()).apply();
                            end(event);
                        });
                }catch(Exception e){p.stop();throw e;}
            }
            android.util.Log.i("DafeilongBridge","Foreground ready assist="+assist+" restored="+restored);
            wire=new Wire(this,origin,key,controller);wire.streamPet(PetJournal.get(this));wire.start();watchNetwork();DesktopPet.sync();
        }catch(Exception e){
            android.util.Log.e("DafeilongBridge","Foreground service startup failed",e);
            end(e instanceof Touch.Refusal?e.getMessage():"启动失败："+e.getClass().getSimpleName());
        }
        return assist&&reason.get()==null?START_STICKY:START_NOT_STICKY;
    }
    @Override public void update(String s){
        main.post(()->{
            if(closed)return;
            status=s;paired=wire!=null&&wire.paired();
            getSystemService(NotificationManager.class).notify(310,notice(s));
        });
    }
    @Override public synchronized void end(String why){
        if(closed||!reason.compareAndSet(null,why))return;
        Binding.revoke(this);
        android.util.Log.i("DafeilongBridge","First stop: "+why);
        if(Looper.myLooper()==main.getLooper())stopSelf();else main.post(this::stopSelf);
    }
    @Override public void onDestroy(){
        closed=true;running=false;paired=false;instance=null;
        DesktopPet.sync();
        reason.compareAndSet(null,"系统销毁服务");
        status=reason.get();
        getSharedPreferences("lifecycle",0).edit().putString("lastStop",status)
            .putLong("lastStopAt",System.currentTimeMillis()).apply();
        if(watchingScreen)unregisterReceiver(screen);
        android.util.Log.i("DafeilongBridge","Destroyed: "+status);
        main.removeCallbacksAndMessages(null);
        if(observing)getContentResolver().unregisterContentObserver(access);
        if(changes!=null)try{getSystemService(ConnectivityManager.class).unregisterNetworkCallback(changes);}
        catch(IllegalArgumentException e){android.util.Log.w("DafeilongBridge","Network callback unavailable",e);}
        if(wire!=null)wire.close();
        if(capture!=null)capture.close();
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    private Touch live()throws Touch.Refusal{
        Touch touch=Touch.active;
        if(closed||reason.get()!=null)throw new Touch.Refusal("STOPPED");
        if(paused())throw new Touch.Refusal("SCREEN_PAUSED");
        if(touch==null)throw new Touch.Refusal("ACCESSIBILITY_RECONNECTING");
        return touch;
    }
    private boolean paused(){
        var guard=getSystemService(KeyguardManager.class);
        return !getSystemService(PowerManager.class).isInteractive()||guard.isDeviceLocked()||guard.isKeyguardLocked();
    }
    private void info(JSONObject out,Set<String> allowed)throws Exception{
        var cm=getSystemService(ConnectivityManager.class);
        var caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
        out.put("model",Build.MANUFACTURER+" "+Build.MODEL).put("api",Build.VERSION.SDK_INT)
            .put("cellular",caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
            .put("wifi",caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            .put("vpn",caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            .put("vpnScope","bridge_default_network")
            .put("connections",wire.connections()).put("recoveryMs",wire.recoveryMs()).put("screenPaused",paused()).put("accessibilityReady",Touch.active!=null).put("sessionMode","until_stopped")
            .put("allowed",new JSONArray(allowed));
    }
    @Override public void execute(JSONObject q,JSONObject out,BooleanSupplier current)throws Exception{
        if(closed||reason.get()!=null)throw new Touch.Refusal("STOPPED");
        String op=q.getString("op");
        if(op.equals("bubble")){
            if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            DotBubble.remote(q,out);return;
        }
        if(op.equals("attention")){
            if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            Attention.pulse(this,q,out);return;
        }
        if(PetJournal.handles(op)){
            if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            PetJournal.get(this).execute(q,out);return;
        }
        Set<String> allowed=op.equals("status")?AppScope.read(this):AppScope.current(this);
        info(out,allowed);
        out.put("allApps",allowed instanceof AppScope.All);
        int displayId=q.optInt("display",0);
        out.put("display",displayId);
        boolean png=q.optString("format").equals("png");
        int quality=q.optInt("quality",86);
        if(op.equals("status")||op.equals("mobileProbe")){
            var life=getSharedPreferences("lifecycle",0);
            out.put("version",BuildConfig.VERSION_NAME).put("versionCode",BuildConfig.VERSION_CODE)
                .put("controllerBound",true).put("captureMode",assist?"accessibility":"mediaProjection").put("restored",restored)
                .put("processId",android.os.Process.myPid()).put("taskRemovedAt",taskRemovedAt)
                .put("lastStop",life.getString("lastStop",null)).put("lastStopAt",life.getLong("lastStopAt",0))
                .put("projectionStop",life.getString("projectionStop",null)).put("projectionStopAt",life.getLong("projectionStopAt",0));
            if(previousExit!=null)out.put("exitReason",previousExit.getReason()).put("exitAt",previousExit.getTimestamp());
            var displays=new JSONArray();
            for(var d:getSystemService(android.hardware.display.DisplayManager.class).getDisplays()){
                if(!d.isValid()||"大肥龙 · 按需共享".equals(d.getName()))continue;
                var g=Geometry.current(d);
                displays.put(new JSONObject().put("id",d.getDisplayId()).put("name",d.getName())
                    .put("width",g.width()).put("height",g.height()));
            }
            out.put("displays",displays).put("userChoice",userChoice);
            Touch service=Touch.active;
            out.put("dotRoute",DotLauncher.route).put("launchPending",service!=null&&service.launching());
            SharedFiles.describe(this,out);
            DesktopPet.describe(out);
            Attention.describe(this,out);
            DotBubble.describe(out);
            PetJournal.describe(this,out);
            MobileNetwork.describe(this,out);
            if(op.equals("mobileProbe")){
                if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
                MobileNetwork.checkRelay(this,out);
            }
            out.put("ok",true);return;
        }
        if(!op.equals("screen")&&!op.equals("state")&&!op.equals("nodes"))DesktopPet.work();
        if(op.equals("files")||op.equals("clipboard")){
            if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            if(op.equals("files"))SharedFiles.execute(this,q,out);
            else ClipboardActivity.transfer(live(),q,out);
            return;
        }
        int epoch=screenEpoch;
        BooleanSupplier valid=()->current.getAsBoolean()&&epoch==screenEpoch;
        if(displayId!=0&&userChoice)throw new Touch.Refusal("PROJECTION_SCOPE");
        boolean launch=op.equals("launch"),batch=op.equals("nodes");
        boolean read=op.equals("screen")||op.equals("state")||op.equals("ocr");
        out.put("stage",read||batch?"observe":"preflight").put("dispatched",false).put("outcome","unknown");
        if(!assist&&displayId==0&&op.equals("screen")&&Touch.active==null&&allowed instanceof AppScope.All&&!paused()){
            Geometry g=Geometry.current(getSystemService(android.hardware.display.DisplayManager.class).getDisplay(0));
            Touch.Page surface=new Touch.Page("",-1,new android.graphics.Rect(0,0,g.width(),g.height()),List.of(),new JSONArray(),g);
            String image=capture.take(surface,png,quality);
            if(!valid.getAsBoolean()||!AppScope.all(this)||paused()||closed)throw new Touch.Refusal("OUTSIDE_SCOPE");
            last=Vault.random(12);previous=surface;previousDisplay=displayId;generation=wire.connections();
            out.put("ok",true).put("frame",last).put("nodes",new JSONArray()).put("pkg","")
               .put("width",g.w()).put("height",g.h()).put("rotation",g.rotation()*90).put(png?"png":"jpeg",image)
               .put("stage","observed").put("observation","image").put("nodeError","ACCESSIBILITY_RECONNECTING");
            return;
        }
        Touch touch=live();
        String feedback="read";
        if(!read){
            if(launch){
                String target=q.getString("pkg");
                if(AppScope.permits(allowed,target))out.put("target",target);
                if(!valid.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
                last="";
                long started=SystemClock.elapsedRealtime();
                feedback=live().launch(target,q.optString("panel",""),AppScope.current(this),displayId,
                    ()->valid.getAsBoolean()&&!closed&&!paused()&&reason.get()==null);
                out.put("launchMs",SystemClock.elapsedRealtime()-started);
                if(feedback.equals("launch_pending")){
                    out.put("ok",false).put("error","RESULT_UNKNOWN").put("stage","launch")
                        .put("feedback",feedback).put("outcome","unknown").remove("dispatched");
                    return;
                }
            }else if(Touch.independentNavigation(op,AppScope.current(this))){
                if(!valid.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
                last="";
                feedback=live().navigate(op);
            }else{
                if(batch&&(epoch!=previousEpoch||displayId!=previousDisplay||last.isEmpty()||!last.equals(q.optString("frame"))||generation!=wire.connections()))
                    throw new Touch.Refusal("STALE_FRAME");
                Touch.Page p=touch.read(allowed,false,displayId,userChoice);
                if(!valid.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
                if(!AppScope.permits(AppScope.current(this),p.pkg()))throw new Touch.Refusal("OUTSIDE_SCOPE");
                if(batch){
                    if(!p.sameSurface(previous)||previous.view()==null)throw new Touch.Refusal("STALE_FRAME");
                    var v=previous.view();
                    int from=v.nodes.length();
                    v.advance();
                    if(!live().read(AppScope.current(this),false,displayId,userChoice).sameSurface(previous))throw new Touch.Refusal("STALE_FRAME");
                    if(!valid.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
                    v.output(out,from);
                    out.put("pkg",p.pkg()).put("frame",last).put("ok",true).put("stage","observed").put("feedback","read");
                    return;
                }
                last="";
                feedback=live().act(q,p,()->valid.getAsBoolean()&&!closed&&!paused()&&reason.get()==null);
            }
            if(q.has("sequenceTotal"))out.put("sequenceCompleted",q.getInt("sequenceCompleted")).put("sequenceTotal",q.getInt("sequenceTotal"));
            boolean sent=!"rejected".equals(feedback);
            out.put("dispatched",sent).put("systemFeedback",feedback).put("feedback",feedback)
                .put("ok",sent&&!"cancelled".equals(feedback)&&!"gesture_unknown".equals(feedback));
            if(!out.getBoolean("ok"))out.put("error",feedback.toUpperCase(Locale.ROOT));
        }
        last="";
        out.put("stage","observe");
        try{
            if(!read){
                touch.waitForChange(180);
                touch.settle(100);
            }
            Result result=readBack(op,q.optString("pkg"),valid,
                ()->live().read(AppScope.current(this),true,displayId,userChoice),()->live().read(AppScope.current(this),false,displayId,userChoice),
                p->!assist&&displayId==0?capture.take(p,png,quality):live().captureDisplay(displayId,p,png,quality),ms->{touch.waitForChange(ms);touch.settle(80);});
            Touch.Page after=result.page();
            out.put("stage","scope_check");
            if(!AppScope.permits(AppScope.current(this),after.pkg()))throw new Touch.Refusal("OUTSIDE_SCOPE");
            live();
            Geometry g=after.geo();
            if(!valid.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            if(after.window()==-1&&after.pkg().isEmpty()){
                out.put("nodeError","NO_ACCESSIBLE_WINDOW");
                if(result.imageError()!=null)out.put("imageError",result.imageError());
                if(result.jpeg()==null)throw new Touch.Refusal("NO_ACCESSIBLE_WINDOW");
            }
            previousEpoch=epoch;
            previous=after;previousDisplay=displayId;generation=wire.connections();last=Vault.random(12);
            if(after.view()!=null)after.view().output(out,0);
            else out.put("nodes",new JSONArray()).put("truncated",false);
            out.put("window",after.window()).put("stableCapture",result.jpeg()!=null).put("frame",last).put("pkg",after.pkg())
                .put("width",g.w()).put("height",g.h()).put("displayWidth",g.width()).put("displayHeight",g.height())
                .put("rotation",g.rotation()*90).put("capturedAt",System.currentTimeMillis()).put(png?"png":"jpeg",result.jpeg())
                .put("stage","observed").put("observation",result.jpeg()!=null?"screen":"nodes");
            if(out.has("nodeError"))out.put("observation","image");
            if(result.imageError()!=null)out.put("imageError",result.imageError());
            if(read)out.put("ok",true).put("feedback","read");
            if(op.equals("ocr")||q.optBoolean("ocr")){
                if(result.jpeg()!=null)Recognition.read(result.jpeg(),out);
                else out.put("ocrError",result.imageError());
                if(op.equals("ocr")&&!out.has("ocr"))out.put("ok",false).put("error","OCR_UNAVAILABLE");
            }
            if(launch)out.put("feedback","launch_observed").put("outcome","foreground_verified");
            if(op.equals("text")&&feedback.equals("private_text_accepted")){
                out.put("outcome","accepted_without_echo");
            }
            if(op.equals("text")&&out.getBoolean("ok")&&!feedback.equals("private_text_accepted")){
                var focus=touch.focusedInput(after,displayId);
                boolean seen=focus!=null&&focus.refresh()&&focus.getWindowId()==after.window()&&!focus.isPassword()
                    &&q.optString("expected",q.optString("text")).contentEquals(focus.getText()==null?"":focus.getText());
                out.put("feedback",seen?"text_observed":"text_unconfirmed").put("outcome",seen?"text_verified":"unknown");
            }
        }catch(Exception failed){
            String why=failed instanceof Touch.Refusal?failed.getMessage():"DEVICE_"+failed.getClass().getSimpleName();
            out.put("observation","failed").put("observationError",why);
            if(read)throw failed;
            if(! (failed instanceof Touch.Refusal))android.util.Log.w("DafeilongBridge","Observation failed",failed);
        }
    }

    record Result(Touch.Page page,String jpeg,String imageError){}
    interface ReadPage {Touch.Page get()throws Exception;}
    interface TakeImage {String get(Touch.Page page)throws Exception;}
    interface Pause {void forMs(int ms)throws InterruptedException;}

    // Only the observations below can be retried. The action is dispatched once above.
    static Result readBack(String op,String target,BooleanSupplier current,ReadPage read,
                           TakeImage take,Pause pause)throws Exception{
        return readBack(op,target,current,read,read,take,pause);
    }
    static Result readBack(String op,String target,BooleanSupplier current,ReadPage read,ReadPage surface,
                           TakeImage take,Pause pause)throws Exception{
        boolean launch=op.equals("launch");
        boolean settle=launch||op.equals("tap")||op.equals("back");
        int max=launch?20:6;
        long until=SystemClock.elapsedRealtime()+(launch?4200:2500);
        for(int n=1;;n++){
            if(!current.getAsBoolean())throw new Touch.Refusal("TRANSPORT_CHANGED");
            try{
                Touch.Page before=settle?surface.get():read.get();
                if(launch&&!before.pkg().equals(target))throw new Touch.Refusal("LAUNCH_UNCONFIRMED");
                if(settle){
                    // Keyboard insets and launching app bounds can lag behind accessibility events.
                    pause.forMs(200);
                    Touch.Page next=read.get();
                    if(!before.sameSurface(next))throw new Touch.Refusal("WINDOW_CHANGED");
                    // On Xiaomi an entering window may report the target package
                    // with shifted bounds or a tree containing no visible nodes.
                    if(launch&&n<max&&SystemClock.elapsedRealtime()<until&&
                        (next.entering()||
                         (next.nodes().length()==0&&next.view()!=null&&next.view().visited>1)))
                        throw new Touch.Refusal("WINDOW_CHANGED");
                    before=next;
                }
                String jpeg=null,imageError=null;
                if(!op.equals("state"))try{jpeg=take.get(before);}
                catch(Touch.Refusal e){imageError=e.getMessage();}
                catch(RuntimeException e){
                    imageError="IMAGE_"+e.getClass().getSimpleName();
                    android.util.Log.w("DafeilongBridge","Image failed",e);
                }
                Touch.Page after=surface.get();
                if(!before.sameSurface(after))throw new Touch.Refusal("WINDOW_CHANGED");
                return new Result(before,jpeg,imageError);
            }catch(Touch.Refusal denied){
                boolean transientFailure=switch(denied.getMessage()){
                    case "NO_ACCESSIBLE_WINDOW","NO_VISIBLE_APP","MULTIPLE_APPS",
                         "SYSTEM_OVERLAY","WINDOW_CHANGED" -> true;
                    case "OUTSIDE_SCOPE","LAUNCH_UNCONFIRMED" -> launch;
                    default -> false;
                };
                if(!transientFailure||n>=max||SystemClock.elapsedRealtime()>=until)throw denied;
                pause.forMs(150);
            }
        }
    }
}
