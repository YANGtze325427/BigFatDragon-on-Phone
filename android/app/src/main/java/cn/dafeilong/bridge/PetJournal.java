package cn.dafeilong.bridge;

import android.content.*;
import android.database.DatabaseUtils;
import android.database.sqlite.*;
import android.util.Log;
import java.util.List;
import org.json.*;

// Only local pet actions, never screen contents, coordinates, app usage or chat text.
// The database lives in the app sandbox. A read never consumes a report.
final class PetJournal extends SQLiteOpenHelper {
    private static final List<String> KINDS=List.of("poke","lift","throw","land","rebound","open");
    private static PetJournal instance;
    private static volatile String fault;
    static synchronized PetJournal get(Context context){
        if(instance==null)instance=new PetJournal(context.getApplicationContext());
        return instance;
    }
    PetJournal(Context context){
        super(context,"pet-events.db",null,3);
        setWriteAheadLoggingEnabled(true);
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE actions(id INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,at INTEGER NOT NULL,ordinal INTEGER NOT NULL,report TEXT)");
        db.execSQL("CREATE INDEX openings ON actions(kind,id)");
        outbox(db);
        comboTable(db);
        db.execSQL("CREATE TABLE counters(kind TEXT PRIMARY KEY,total INTEGER NOT NULL,n INTEGER NOT NULL,lastAt INTEGER NOT NULL)");
        for(String kind:KINDS)db.execSQL("INSERT INTO counters VALUES(?,0,0,0)",new Object[]{kind});
        db.execSQL("CREATE TABLE inbox(stream TEXT PRIMARY KEY,acked INTEGER NOT NULL,receipt TEXT,lastOpen INTEGER NOT NULL)");
        db.execSQL("INSERT INTO inbox VALUES(?,0,NULL,0)",new Object[]{Vault.random(16)});
    }
    private static void outbox(SQLiteDatabase db){
        db.execSQL("CREATE TABLE outbound AS SELECT id,kind,at,ordinal FROM actions");
        db.execSQL("CREATE UNIQUE INDEX outbound_id ON outbound(id)");
    }
    private static void comboTable(SQLiteDatabase db){
        db.execSQL("CREATE TABLE combo(current INTEGER NOT NULL,best INTEGER NOT NULL,achievedAt INTEGER NOT NULL)");
        db.execSQL("INSERT INTO combo VALUES(0,0,0)");
    }
    private static void comboAction(SQLiteDatabase db,String kind,long at){
        if("throw".equals(kind)){
            db.execSQL("UPDATE combo SET current=current+1,best=MAX(best,current+1),achievedAt=CASE WHEN current+1>best THEN ? ELSE achievedAt END",
                new Object[]{at});
        }else if("land".equals(kind)||"rebound".equals(kind)){
            db.execSQL("UPDATE combo SET current=0");
        }
    }
    @Override public void onUpgrade(SQLiteDatabase db,int old,int current){
        if(old<2)outbox(db);
        if(old<3){
            comboTable(db);
            try(var events=db.rawQuery("SELECT kind,at FROM actions WHERE kind IN ('throw','land','rebound') ORDER BY id",null)){
                while(events.moveToNext())comboAction(db,events.getString(0),events.getLong(1));
            }
            db.execSQL("UPDATE combo SET current=0");
        }
    }
    synchronized JSONObject combo()throws JSONException{
        try(var row=getReadableDatabase().rawQuery("SELECT current,best,achievedAt FROM combo",null)){
            row.moveToFirst();
            return new JSONObject().put("current",row.getLong(0)).put("best",row.getLong(1)).put("achievedAt",row.getLong(2));
        }
    }
    synchronized void endCombo(){getWritableDatabase().execSQL("UPDATE combo SET current=0");}
    synchronized void restoreCombo(JSONObject saved){
        if(saved==null)return;
        var db=getWritableDatabase();
        if(!saved.optString("stream").equals(DatabaseUtils.stringForQuery(db,"SELECT stream FROM inbox",null)))return;
        long best=saved.optLong("best"),at=saved.optLong("achievedAt");
        if(best>0&&at>0)db.execSQL("UPDATE combo SET best=?,achievedAt=? WHERE best<?",new Object[]{best,at,best});
    }

    // Upload and chat acknowledgements have separate lifetimes. In particular,
    // consuming a double-tap report cannot erase an unsent individual action.
    private volatile Runnable notifyUpload;
    synchronized void listen(Runnable listener){notifyUpload=listener;}
    synchronized void unlisten(Runnable listener){if(notifyUpload==listener)notifyUpload=null;}
    synchronized JSONObject batch()throws JSONException{
        var db=getWritableDatabase();
        JSONArray items=new JSONArray();
        try(var c=db.rawQuery("SELECT id,kind,at,ordinal FROM outbound ORDER BY id LIMIT 32",null)){
            while(c.moveToNext())items.put(new JSONObject().put("eventId",c.getLong(0))
                .put("kind",c.getString(1)).put("at",c.getLong(2)).put("ordinal",c.getLong(3)));
        }
        if(items.length()==0)return null;
        return new JSONObject().put("op","petPush").put("items",items)
            .put("stream",DatabaseUtils.stringForQuery(db,"SELECT stream FROM inbox",null))
            .put("through",items.getJSONObject(items.length()-1).getLong("eventId"));
    }
    synchronized void stored(String stream,long through){
        var db=getWritableDatabase();
        if(!stream.equals(DatabaseUtils.stringForQuery(db,"SELECT stream FROM inbox",null)))return;
        db.delete("outbound","id<=?",new String[]{Long.toString(through)});
    }


    static void record(Context c,String kind){
        try{
            get(c).append(kind,System.currentTimeMillis(),kind.equals("open")?DotLauncher.route:null);
            if("land".equals(kind)||"rebound".equals(kind))ComboBoard.afterRound(c);
        }
        catch(Exception e){
            fault=e.getClass().getSimpleName();
            Log.e("DafeilongBridge","Pet log write failed: "+fault);
        }
    }
    static void describe(Context c,JSONObject out)throws JSONException{
        try{
            JSONObject page=new JSONObject();
            get(c).execute(new JSONObject().put("op","petReports").put("limit",1),page);
            out.put("petInbox",page).put("petCombo",get(c).combo());
        }catch(RuntimeException e){fault=e.getClass().getSimpleName();}
        if(fault!=null)out.put("petJournalError",fault);
    }
    private static long number(SQLiteDatabase db,String sql){
        return DatabaseUtils.longForQuery(db,sql,null);
    }
    private static JSONObject counters(SQLiteDatabase db,int column)throws JSONException{
        JSONObject values=new JSONObject();
        try(var c=db.rawQuery("SELECT kind,total,n,lastAt FROM counters",null)){
            while(c.moveToNext())values.put(c.getString(0),c.getLong(column));
        }
        return values;
    }
    synchronized long append(String kind,long at,String route)throws JSONException{
        if(!KINDS.contains(kind))throw new IllegalArgumentException();
        var db=getWritableDatabase();
        db.beginTransaction();
        try{
            db.execSQL("UPDATE counters SET total=total+1,n=n+1,lastAt=? WHERE kind=?",new Object[]{at,kind});
            db.execSQL("INSERT INTO actions(kind,at,ordinal) SELECT kind,?,total FROM counters WHERE kind=?",new Object[]{at,kind});
            long id=number(db,"SELECT last_insert_rowid()");
            db.execSQL("INSERT INTO outbound SELECT id,kind,at,ordinal FROM actions WHERE id=?",new Object[]{id});
            comboAction(db,kind,at);
            if("open".equals(kind)){
                long prev=number(db,"SELECT lastOpen FROM inbox");
                JSONObject counts=counters(db,2);
                counts.remove("open");
                var summary=new JSONObject().put("after",prev).put("counts",counts)
                    .put("totals",counters(db,1)).put("route",route).put("source","pet_double_tap")
                    .put("navigation","intent_accepted");
                db.execSQL("UPDATE actions SET report=? WHERE id=?",new Object[]{summary.toString(),id});
                db.execSQL("UPDATE counters SET n=0");
                db.execSQL("UPDATE inbox SET lastOpen=?",new Object[]{id});
            }
            db.setTransactionSuccessful();
            return id;
        }finally{
            db.endTransaction();
            Runnable listener=notifyUpload;
            if(listener!=null)listener.run();
        }
    }
    static boolean readOp(String op){return "petReports".equals(op)||"petEvents".equals(op);}
    static boolean handles(String op){return readOp(op)||"petAck".equals(op);}
    private static void error(JSONObject out,String error)throws JSONException{
        out.put("ok",false).put("error",error);
    }
    // Only the oldest outstanding opening can be acknowledged. An uncertain HTTP
    // result can be retried with the same stable event ID and delivery receipt.
    synchronized void execute(JSONObject q,JSONObject out)throws JSONException{
        String op=q.getString("op");
        if(!handles(op))throw new IllegalArgumentException();
        var db=getWritableDatabase();
        String stream=DatabaseUtils.stringForQuery(db,"SELECT stream FROM inbox",null);
        long acked=number(db,"SELECT acked FROM inbox");
        out.put("stream",stream).put("acked",acked).put("now",System.currentTimeMillis());
        if(q.has("stream")&&!stream.equals(q.optString("stream"))){error(out,"PET_STREAM_CHANGED");return;}
        if("petAck".equals(op)){
            long id=q.optLong("eventId",-1);
            String receipt=q.optString("receipt","").trim();
            if(!q.has("stream")||id<1||receipt.isEmpty()){error(out,"BAD_ARGUMENT");return;}
            if(id<=acked){out.put("ok",true).put("duplicate",true);return;}
            if(id!=number(db,"SELECT COALESCE(MIN(id),0) FROM actions WHERE kind='open'")){
                error(out,"PET_ACK_OUT_OF_ORDER");return;
            }
            db.beginTransaction();
            try{
                db.execSQL("UPDATE inbox SET acked=?,receipt=?",new Object[]{id,receipt});
                db.delete("actions","id<=?",new String[]{Long.toString(id)});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            out.put("ok",true).put("duplicate",false).put("acked",id);return;
        }
        boolean reports="petReports".equals(op);
        long after=q.optLong("after",0);
        int limit=q.optInt("limit",reports?10:40);
        if(after<0||limit<1||limit>50||(after!=0&&!q.has("stream"))){error(out,"BAD_ARGUMENT");return;}
        long cursor=Math.max(after,acked);
        String where=reports?" AND kind='open'":"";
        JSONArray rows=new JSONArray();
        boolean more=false;
        try(var c=db.rawQuery("SELECT id,kind,at,ordinal,report FROM actions WHERE id>?"+where+" ORDER BY id LIMIT ?",
                new String[]{Long.toString(cursor),Integer.toString(limit+1)})){
            while(c.moveToNext()){
                if(rows.length()==limit){more=true;break;}
                cursor=c.getLong(0);
                JSONObject row=c.isNull(4)?new JSONObject():new JSONObject(c.getString(4));
                rows.put(row.put("eventId",cursor).put("key",stream+"-"+cursor).put("kind",c.getString(1))
                    .put("at",c.getLong(2)).put("ordinal",c.getLong(3)));
            }
        }
        out.put("uploadPending",number(db,"SELECT COUNT(*) FROM outbound"));
        out.put("ok",true).put("items",rows).put("next",cursor).put("more",more)
            .put("pending",number(db,"SELECT COUNT(*) FROM actions WHERE kind='open'"))
            .put("totals",counters(db,1)).put("lastAt",counters(db,3));
        if(fault!=null)out.put("journalError",fault);
    }
}
