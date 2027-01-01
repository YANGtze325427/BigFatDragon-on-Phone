package cn.dafeilong.bridge;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;

final class ComboBoard {
    private static final String ORIGIN="https://dafeilong-leaderboard.dragon-125d873528.workers.dev";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("combo-board",0);}
    private static String key(Context c){
        var p=prefs(c);String value=p.getString("key","");
        if(value.isEmpty()){value=Vault.random(32);p.edit().putString("key",value).commit();}
        return value;
    }
    private static JSONObject call(String method,String token,JSONObject body)throws Exception{
        var req=(HttpURLConnection)new URL(ORIGIN+"/api/scores").openConnection();
        req.setConnectTimeout(7000);req.setReadTimeout(7000);req.setRequestMethod(method);
        if(token!=null)req.setRequestProperty("Authorization","Bearer "+token);
        if(body!=null){req.setDoOutput(true);req.setRequestProperty("Content-Type","application/json");
            try(var out=req.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
        try{
            if(req.getResponseCode()!=200)throw new IOException("HTTP "+req.getResponseCode());
            try(var in=req.getInputStream();var out=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
                return new JSONObject(out.toString("UTF-8"));
            }
        }finally{req.disconnect();}
    }
    private static JSONObject publish(Context c,String name,JSONObject score)throws Exception{
        long best=score.getLong("best");
        if(best<1)throw new IllegalStateException("先摔一次龙龙喵");
        var result=call("POST",key(c),new JSONObject().put("name",name).put("combo",best).put("achievedAt",score.getLong("achievedAt")));
        prefs(c).edit().putString("name",name).putLong("uploaded",best).apply();
        return result;
    }
    static void afterRound(Context c){
        Context app=c.getApplicationContext();var prefs=prefs(app);
        if(prefs.getString("name","").isEmpty())return;
        IO.execute(()->{
            try{
                String name=prefs.getString("name","");
                JSONObject score=PetJournal.get(app).combo();
                if(!name.isEmpty()&&score.getLong("best")>prefs.getLong("uploaded",0))publish(app,name,score);
            }catch(Exception ignored){/* next round or opening the leaderboard retries */}
        });
    }
    static void show(Activity a){
        var root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(18*a.getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad/2,pad,pad/2);
        var mine=new TextView(a);mine.setTextSize(18);root.addView(mine);
        var nickname=new EditText(a);nickname.setSingleLine(true);nickname.setHint("排行榜昵称");
        nickname.setText(prefs(a).getString("name",""));root.addView(nickname);
        var scores=new TextView(a);scores.setTextSize(16);scores.setText("加载中…");
        var scroll=new ScrollView(a);scroll.addView(scores);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        try{
            var r=PetJournal.get(a).combo();mine.setText("我的最高纪录："+r.getLong("best")+" Combo");
        }catch(Exception e){mine.setText("纪录读取失败");}
        var dialog=new AlertDialog.Builder(a).setTitle("全球连摔榜")
            .setView(root).setPositiveButton("加入 / 更新纪录",null)
            .setNeutralButton("退出排行榜",null).setNegativeButton("关闭",null).create();
        dialog.show();dialog.getWindow().setLayout(-1,Math.round(a.getResources().getDisplayMetrics().heightPixels*.78f));
        java.util.function.Consumer<JSONObject> draw=result->{
            StringBuilder b=new StringBuilder();
            JSONArray list=result.optJSONArray("entries");
            if(list!=null)for(int i=0;i<list.length();i++){
                JSONObject e=list.optJSONObject(i);
                if(e!=null)b.append(i+1).append(".  ").append(e.optString("name")).append("  ").append(e.optLong("combo")).append(" Combo  ").append(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(new java.util.Date(e.optLong("achievedAt")))).append("\n");
            }
            scores.setText(b.length()==0?"等待第一位摔龙玩家！":b.toString());
        };
        IO.execute(()->{
            try{var r=call("GET",null,null);MAIN.post(()->draw.accept(r));}
            catch(Exception e){MAIN.post(()->scores.setText("排行榜加载失败，请重新打开。"));}
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=nickname.getText().toString().trim();
            if(name.isEmpty()){nickname.setError("输入昵称");return;}
            if(name.codePointCount(0,name.length())>40){nickname.setError("昵称太长");return;}
            scores.setText("提交中…");
            IO.execute(()->{
                try{var r=publish(a,name,PetJournal.get(a).combo());MAIN.post(()->draw.accept(r));}
                catch(Exception e){MAIN.post(()->scores.setText("提交失败："+e.getMessage()));}
            });
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            scores.setText("退出中…");
            IO.execute(()->{
                try{var r=call("DELETE",key(a),null);prefs(a).edit().remove("name").remove("uploaded").apply();MAIN.post(()->draw.accept(r));}
                catch(Exception e){MAIN.post(()->scores.setText("退出失败："+e.getMessage()));}
            });
        });
    }
}
