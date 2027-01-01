package cn.dafeilong.bridge;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.json.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class PetJournalTest {
    // Robolectric reuses one class loader across separate test applications.
    // Close only its stale singleton, never clear an actual journal.
    static void isolateApplication(){
        PetJournal old=org.robolectric.util.ReflectionHelpers.getStaticField(PetJournal.class,"instance");
        if(old!=null)old.close();
        org.robolectric.util.ReflectionHelpers.setStaticField(PetJournal.class,"instance",null);
        org.robolectric.util.ReflectionHelpers.setStaticField(PetJournal.class,"fault",null);
    }
    PetJournal journal;
    @Before public void setup(){journal=new PetJournal(RuntimeEnvironment.getApplication());}
    @After public void teardown(){journal.close();}
    JSONObject run(JSONObject q)throws Exception{
        JSONObject r=new JSONObject();journal.execute(q,r);return r;
    }
    JSONObject reports()throws Exception{return run(new JSONObject().put("op","petReports"));}
    JSONObject ack(String stream,long id)throws Exception{
        // This is an isolated persistence test, not a delivery to a chat.
        return run(new JSONObject().put("op","petAck").put("eventId",id).put("stream",stream)
            .put("receipt","TEST-ONLY-"+id));
    }
    @Test public void longReceiptIsAccepted()throws Exception{
        long id=journal.append("open",200,"app_link");
        String stream=reports().getString("stream");
        var q=new JSONObject().put("op","petAck").put("eventId",id).put("stream",stream)
            .put("receipt","TEST-ONLY-"+"x".repeat(300));
        assertTrue(run(q).getBoolean("ok"));
        assertEquals(0,reports().getInt("pending"));
    }
    @Test public void offlineOutboxSurvivesChatAckAndReplaysInBoundedBatches()throws Exception{
        for(int n=0;n<68;n++)journal.append("poke",50+n,null);
        long id=journal.append("open",200,"app_link");
        String stream=reports().getString("stream");
        ack(stream,id);journal.close();setup();
        assertEquals(0,reports().getInt("pending"));assertEquals(69,reports().getInt("uploadPending"));
        var first=journal.batch();assertEquals(32,first.getLong("through"));
        journal.stored("not-original",32);
        assertEquals(first.toString(),journal.batch().toString());
        journal.stored(stream,32);journal.stored(stream,32);
        journal.close();setup();assertEquals(64,journal.batch().getLong("through"));
        journal.stored(stream,64);assertEquals(5,journal.batch().getJSONArray("items").length());
        journal.stored(stream,id);assertNull(journal.batch());assertEquals(0,reports().getInt("uploadPending"));
        assertEquals(68,reports().getJSONObject("totals").getInt("poke"));
    }
    @Test public void distinctOpensRetainIntervalsWhenProcessReopens()throws Exception{
        for(int i=0;i<3;i++)journal.append("poke",5000+i,null);
        journal.append("lift",5004,null);
        journal.close();setup();
        assertEquals(0,reports().getInt("pending"));
        long first=journal.append("open",5005,"app_link");
        journal.append("throw",5006,null);journal.append("land",5007,null);
        journal.append("rebound",5008,null);journal.append("rebound",5009,null);
        long second=journal.append("open",5010,"app_link");
        long third=journal.append("open",4000,"app_link"); // wall clock rolled back
        journal.close();setup();
        JSONObject page=reports();assertEquals(3,page.getInt("pending"));
        JSONArray rows=page.getJSONArray("items");assertEquals(3,rows.length());
        assertEquals(rows.toString(),reports().getJSONArray("items").toString());
        assertEquals(3,rows.getJSONObject(0).getJSONObject("counts").getInt("poke"));
        assertEquals(1,rows.getJSONObject(0).getJSONObject("counts").getInt("lift"));
        assertEquals(0,rows.getJSONObject(0).getJSONObject("counts").getInt("land"));
        JSONObject b=rows.getJSONObject(1);
        assertEquals(first,b.getLong("after"));assertEquals(second,b.getLong("eventId"));
        assertEquals(0,b.getJSONObject("counts").getInt("poke"));
        assertEquals(1,b.getJSONObject("counts").getInt("throw"));
        assertEquals(1,b.getJSONObject("counts").getInt("land"));
        assertEquals(2,b.getJSONObject("counts").getInt("rebound"));
        assertEquals(3,b.getJSONObject("totals").getInt("poke"));
        assertEquals(third,rows.getJSONObject(2).getLong("eventId"));
        assertEquals(0,rows.getJSONObject(2).getJSONObject("counts").getInt("rebound"));
        assertEquals(4000,rows.getJSONObject(2).getLong("at"));
        String stream=page.getString("stream");
        assertEquals("PET_STREAM_CHANGED",ack("e".repeat(32),first).getString("error"));
        assertEquals("PET_ACK_OUT_OF_ORDER",ack(stream,second).getString("error"));
        assertEquals(3,reports().getInt("pending"));
        assertFalse(ack(stream,first).getBoolean("duplicate"));
        journal.append("poke",6000,null);journal.close();setup();
        assertTrue(ack(stream,first).getBoolean("duplicate"));
        assertEquals(2,reports().getInt("pending"));
        assertEquals(second,reports().getJSONArray("items").getJSONObject(0).getLong("eventId"));
        ack(stream,second);ack(stream,third);
        assertEquals(0,reports().getInt("pending"));
        journal.append("open",6100,"app_link");
        JSONObject d=reports().getJSONArray("items").getJSONObject(0);
        assertEquals(1,d.getJSONObject("counts").getInt("poke"));
        assertEquals(4,d.getJSONObject("totals").getInt("poke"));assertEquals(4,d.getInt("ordinal"));
        assertTrue(d.getLong("eventId")>third);
    }
    @Test public void pagedRawEventsAndReportsKeepStableKeys()throws Exception{
        for(int i=0;i<63;i++){
            journal.append("poke",i*10,null);journal.append("open",i*10+5,"app_link");
        }
        for(String op:new String[]{"petEvents","petReports"}){
            var q=new JSONObject().put("op",op).put("limit",7);
            int n=0;long offset=0;var keys=new java.util.HashSet<String>();
            while(true){
                JSONObject r=run(q);var items=r.getJSONArray("items");
                for(int i=0;i<items.length();i++){
                    var e=items.getJSONObject(i);n++;
                    assertTrue(keys.add(e.getString("key")));
                    assertTrue(e.getLong("eventId")>offset);
                    assertEquals(op.equals("petEvents")?n:n*2,e.getInt("eventId"));
                    assertEquals((e.getInt("eventId")-1)*5,e.getLong("at"));
                    offset=e.getLong("eventId");
                }
                assertEquals(offset,r.getLong("next"));
                if(!r.getBoolean("more"))break;
                q.put("after",offset).put("stream",r.getString("stream"));
            }
            assertEquals(op.equals("petEvents")?126:63,n);
        }
        assertEquals(63,reports().getInt("pending"));
        assertFalse(run(new JSONObject().put("op","petEvents").put("limit",51)).getBoolean("ok"));
        assertFalse(run(new JSONObject().put("op","petReports").put("after",1)).getBoolean("ok"));
    }
    @Test public void comboRecordsSurviveAcknowledgementsAndRestarts()throws Exception{
        journal.append("throw",1000,null);
        journal.append("lift",1100,null);
        journal.append("throw",1200,null);
        journal.append("throw",1300,null);
        assertEquals(3,journal.combo().getInt("current"));
        assertEquals(3,journal.combo().getInt("best"));
        assertEquals(1300,journal.combo().getLong("achievedAt"));
        journal.append("rebound",1400,null);
        journal.append("throw",1500,null);
        journal.append("land",1600,null);
        long open=journal.append("open",1700,"app_link");
        ack(reports().getString("stream"),open);
        journal.close();setup();
        assertEquals(0,journal.combo().getInt("current"));
        assertEquals(3,journal.combo().getInt("best"));
        for(int j=0;j<4;j++)journal.append("throw",2000+j,null);
        assertEquals(4,journal.combo().getInt("best"));
        journal.endCombo();
        assertEquals(0,journal.combo().getInt("current"));
        assertEquals(4,journal.combo().getInt("best"));
        var restored=new JSONObject().put("stream",reports().getString("stream")).put("best",51).put("achievedAt",3456);
        journal.restoreCombo(restored);
        assertEquals(51,journal.combo().getLong("best"));
        journal.restoreCombo(restored.put("stream","wrong").put("best",999));
        assertEquals(51,journal.combo().getLong("best"));
    }
}
