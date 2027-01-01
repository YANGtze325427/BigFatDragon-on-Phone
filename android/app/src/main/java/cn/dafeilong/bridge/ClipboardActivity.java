package cn.dafeilong.bridge;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.widget.TextView;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

// Android grants clipboard reads to the focused app. The visible activity
// acquires focus for one request and returns to the previous task.
public final class ClipboardActivity extends Activity {
    private record Request(String value, CompletableFuture<String> reply){}
    private static final AtomicReference<Request> pending=new AtomicReference<>();
    static void transfer(Touch owner,JSONObject q,JSONObject out)throws Exception{
        var request=new Request(q.has("text")?q.getString("text"):null,new CompletableFuture<>());
        if(!pending.compareAndSet(null,request))throw new Touch.Refusal("CLIPBOARD_BUSY");
        try{
            owner.startActivity(new Intent(owner,ClipboardActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            String value=request.reply.get(10,TimeUnit.SECONDS);
            if(request.value==null)out.put("text",value);
            out.put("ok",true).put("feedback",request.value==null?"clipboard_read":"clipboard_written");
        }catch(TimeoutException e){throw new Touch.Refusal("CLIPBOARD_FOCUS_UNAVAILABLE");}
        finally{pending.compareAndSet(request,null);}
    }
    private Request request;
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        request=pending.get();
        if(request==null){finish();return;}
        TextView v=new TextView(this);
        v.setPadding(48,32,48,32);
        v.setText(request.value==null?"读取剪贴板…":"写入剪贴板…");setContentView(v);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(!focus||request==null||request.reply.isDone())return;
        try{
            if(!Bridge.running||request!=pending.get())throw new IllegalStateException();
            var cm=getSystemService(ClipboardManager.class);
            if(request.value!=null)cm.setPrimaryClip(ClipData.newPlainText("手机大肥龙",request.value));
            ClipData clip=cm.getPrimaryClip();
            CharSequence raw=clip==null||clip.getItemCount()==0?null:clip.getItemAt(0).getText();
            String value=raw==null?"":raw.toString();
            if(request.value!=null&&!value.equals(request.value))throw new IllegalStateException();
            request.reply.complete(value);
        }catch(RuntimeException e){request.reply.completeExceptionally(e);}
        finally{finishAndRemoveTask();}
    }
}
