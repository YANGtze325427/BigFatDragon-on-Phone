package cn.dafeilong.bridge;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.*;
import org.json.JSONObject;

// One serial command at a time. Never retry an action after a lost response.
final class Wire implements AutoCloseable {
    interface Host {
        void update(String status);
        void end(String reason);
        void execute(JSONObject q,JSONObject out,java.util.function.BooleanSupplier current)throws Exception;
    }
    private final Host host;
    private final ScheduledExecutorService serial=Executors.newSingleThreadScheduledExecutor();
    // A slow Android binder request must not starve link changes or status.
    private final ExecutorService actions=Executors.newSingleThreadExecutor();
    private final ExecutorService diagnostics=Executors.newSingleThreadExecutor();
    // Only relay request IDs, never action contents. Different requests for
    // the same coordinates must still run. Accessed on the serial receiver.
    private final java.util.LinkedHashSet<String> recent=new java.util.LinkedHashSet<>();
    boolean firstDelivery(String id){
        if(!recent.add(id))return false;
        if(recent.size()>512)recent.remove(recent.iterator().next());
        return true;
    }
    private volatile String inFlight="";
    private volatile long began;
    private final OkHttpClient client=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .pingInterval(15,TimeUnit.SECONDS).connectTimeout(8,TimeUnit.SECONDS).retryOnConnectionFailure(false).build();
    private final String url,key;
    private final String controller;
    private volatile boolean closed;
    private volatile WebSocket socket;
    private int retry;
    private volatile int connects;
    private long lostAt;
    private volatile long recovery=-1;
    long recoveryMs(){return recovery;}
    private volatile boolean hello;
    private volatile boolean paired;
    boolean paired(){return paired;}
    private PetJournal journal;
    private boolean pushReady;
    private String sendingStream;
    private long sending;
    private ScheduledFuture<?> resend;
    private final Runnable changed=()->post(this::upload);
    // Configure before starting this transport. All network state belongs to serial.
    void streamPet(PetJournal source){
        journal=source;source.listen(changed);
    }
    private void resetUpload(){
        sending=0;sendingStream=null;
        if(resend!=null)resend.cancel(false);
        resend=null;
    }
    private void upload(){
        if(!pushReady||closed||socket==null||!hello||journal==null||sending!=0)return;
        try{
            JSONObject q=journal.batch();
            if(q==null)return;
            sending=q.getLong("through");sendingStream=q.getString("stream");
            if(!socket.send(q.toString())){socket.cancel();return;}
        }catch(Exception e){
            android.util.Log.w("DafeilongWire","Pet upload "+e.getClass().getSimpleName());
        }
        // Lost relay receipt: retry only the same idempotent journal prefix.
        if(!closed)resend=serial.schedule(()->{resetUpload();upload();},8,TimeUnit.SECONDS);
    }
    private void restart(){
        WebSocket old=socket;
        socket=null;hello=false;paired=false;retry=0;
        host.update("正在重连中继");
        if(connects>0&&lostAt==0)lostAt=now();
        if(old!=null)old.cancel();
        connect();
    }
    int connections(){return connects;}
    Wire(Host host,String url,String key,String controller){
        if(!controller.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();
        this.host=host;this.url=url;this.key=key;this.controller=controller;
    }
    void resumeLink(){post(this::connect);}
    void start(){post(this::connect);}
    private void post(Runnable task){
        try{serial.execute(()->{if(!closed)task.run();});}catch(RejectedExecutionException ignored){}
    }
    void networkChanged(){
        post(this::restart);
    }
    private synchronized void connect(){
        if(closed||socket!=null)return;
        hello=false;pushReady=false;resetUpload();
        var request=new Request.Builder().url(url+"/api/device").header("Authorization","Bearer "+key)
            .header("X-Control",controller).header("X-Combo-History","1").build();
        socket=client.newWebSocket(request,new WebSocketListener(){
            private final AtomicBoolean dead=new AtomicBoolean();
            @Override public void onMessage(WebSocket ws,String msg){
                post(()->{if(socket==ws&&!dead.get())receive(ws,msg,dead);});
            }
            private void lost(WebSocket ws,int reason){
                if(!dead.compareAndSet(false,true))return;
                post(()->{
                    if(ws!=socket)return;
                    socket=null;paired=false;
                    if(connects>0 && lostAt==0)lostAt=now();
                    android.util.Log.i("DafeilongWire","WebSocket ended; status="+reason);
                    if(reason==401||reason==4001||reason==4003){
                        host.end(switch(reason){
                            case 4001 -> "设备连接已被替换 · 4001";
                            case 4003 -> "设备登记已变更 · 4003";
                            default -> "中继未接受此设备登记 · 401";
                        });return;
                    }
                    int seconds=Math.min(20,1<<Math.min(retry++,5));
                    host.update((reason==403?"中继拒绝访问 · 403":"网络中断")+" · "+seconds+" 秒后重连");
                    if(!closed)try{serial.schedule(Wire.this::connect,seconds,TimeUnit.SECONDS);}
                    catch(RejectedExecutionException e){if(!closed)throw e;}
                });
            }
            @Override public void onClosing(WebSocket ws,int status,String reason){ws.close(1000,null);lost(ws,status);}
            @Override public void onClosed(WebSocket ws,int status,String reason){lost(ws,status);}
            @Override public void onFailure(WebSocket ws,Throwable t,Response response){
                if(!closed&&ws==socket)android.util.Log.i("DafeilongWire","Failure: "+t.getClass().getSimpleName());
                lost(ws,response==null?0:response.code());
            }
        });
    }
    private static long now(){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());}
    private void receive(WebSocket ws,String msg,AtomicBoolean dead){
        try{
            JSONObject q=new JSONObject(msg);
            String op=q.getString("op");
            if(op.equals("hello")){
                hello=true;retry=0;
                if(lostAt>0){recovery=now()-lostAt;lostAt=0;}
                connects++;paired=true;
                if(journal!=null)try{journal.restoreCombo(q.optJSONObject("petCombo"));}
                catch(RuntimeException e){android.util.Log.e("DafeilongWire","Historical combo read failed",e);}
                pushReady=q.optInt("petProtocol")==1;upload();
                android.util.Log.i("DafeilongWire","connected generation="+connects+" paired="+paired);
                host.update("云端已绑定 · 连接正常");
                return;
            }
            if(op.equals("petStored")){
                if(journal!=null&&sending>0&&sending==q.optLong("through",-1)&&
                        sendingStream.equals(q.optString("stream"))){
                    journal.stored(sendingStream,sending);resetUpload();upload();
                }
                return;
            }
            if(!firstDelivery(q.getString("id")))return;
            ExecutorService executor=("status".equals(op)||PetJournal.readOp(op))?diagnostics:actions;
            executor.execute(()->dispatch(ws,q,op,dead));
        }catch(RejectedExecutionException ignored){}
        catch(Exception ex){android.util.Log.w("DafeilongWire","Protocol: "+ex.getClass().getSimpleName());ws.close(1008,"protocol");}
    }
    private void dispatch(WebSocket ws,JSONObject q,String op,AtomicBoolean dead){
        boolean action=!"status".equals(op)&&!PetJournal.readOp(op);
        try{
            if(action){began=now();inFlight=op;}
            String id=q.getString("id");
            JSONObject out=new JSONObject().put("id",id).put("ok",false);
            long start=now();
            java.util.function.BooleanSupplier current=()->!closed && !dead.get() && socket==ws && hello;
            boolean finish=false;
            try{
                if(!current.getAsBoolean())throw new Touch.Refusal("EXPIRED");
                if(op.equals("disconnect")){
                    out.put("ok",true);finish=true;
                }else host.execute(q,out,current);
            }catch(Touch.Refusal e){out.put("error",e.getMessage());}
            catch(IllegalArgumentException e){out.put("error","BAD_ARGUMENT");}
            catch(Exception e){
                android.util.Log.w("DafeilongWire","Command "+op+" failed in "+out.optString("stage","execute")+": "+e.getClass().getSimpleName());
                out.put("error","DEVICE_"+e.getClass().getSimpleName());
            }
            String active=inFlight;
            if(!action&&!active.isEmpty())out.put("inFlight",active).put("inFlightMs",Math.max(0,now()-began));
            out.put("deviceMs",now()-start);
            if(!closed && !dead.get() && socket==ws && !ws.send(out.toString()))ws.cancel();
            if(finish){ws.close(1000,"revoked");host.end("云端已断开");}
        }catch(Exception ex){android.util.Log.w("DafeilongWire","Protocol: "+ex.getClass().getSimpleName());ws.close(1008,"protocol");}
        finally{if(action)inFlight="";}
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        if(journal!=null)journal.unlisten(changed);
        WebSocket closing=socket;
        socket=null;
        serial.shutdownNow();actions.shutdownNow();diagnostics.shutdownNow();
        // Service.onDestroy runs on Android's main thread. Even evictAll() may
        // synchronously write TLS close_notify. Move all socket cleanup off it.
        closeTransportAsync(()->{
            try{
                if(closing!=null)closing.cancel();
                client.dispatcher().cancelAll();
                client.connectionPool().evictAll();
            }finally{
                client.dispatcher().executorService().shutdown();
                android.util.Log.i("DafeilongWire","transport closed on "+Thread.currentThread().getName());
            }
        });
    }
    static Thread closeTransportAsync(Runnable cleanup){
        Thread worker=new Thread(cleanup,"dafeilong-transport-close");
        worker.start();
        return worker;
    }
}
