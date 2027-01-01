package cn.dafeilong.bridge;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class WireTest {
    @Before public void isolateJournal(){PetJournalTest.isolateApplication();}
    private String url,token="";
    JSONObject post(String api,JSONObject body)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url+"/api/"+api).openConnection();
        c.setDoOutput(true);c.setConnectTimeout(4000);c.setReadTimeout(15000);
        c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Authorization","Bearer "+token);
        try(var os=c.getOutputStream()){os.write(body.toString().getBytes(StandardCharsets.UTF_8));}
        try(var in=c.getResponseCode()==200?c.getInputStream():c.getErrorStream()){
            return new JSONObject(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }finally{c.disconnect();}
    }
    @Test public void duplicateRelayEnvelopeIsNotExecutedTwice(){
        try(Wire wire=new Wire(null,"https://test.invalid","a".repeat(64),"b".repeat(64))){
            assertTrue(wire.firstDelivery("a"));assertFalse(wire.firstDelivery("a"));
            assertTrue(wire.firstDelivery("b"));
            for(int n=0;n<700;n++)assertTrue(wire.firstDelivery("new-"+n));
            assertFalse(wire.firstDelivery("new-699"));
        }
    }
    @Test public void transportCleanupNeverRunsOnCallingThread()throws Exception{
        Thread caller=Thread.currentThread();
        CountDownLatch cleanupStarted=new CountDownLatch(1);
        CountDownLatch finishCleanup=new CountDownLatch(1);
        AtomicReference<Thread> actual=new AtomicReference<>();
        Thread worker=Wire.closeTransportAsync(()->{
            actual.set(Thread.currentThread());cleanupStarted.countDown();
            try{finishCleanup.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}
        });
        try{
            assertTrue(cleanupStarted.await(3,TimeUnit.SECONDS));
            assertNotSame(caller,actual.get());
            assertSame(worker,actual.get());
            assertTrue(worker.isAlive());
        }finally{finishCleanup.countDown();worker.join(3000);}
        assertFalse(worker.isAlive());
    }
    private JSONObject readLive(long target)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        do{
            var response=post("call",new JSONObject().put("op","petLive"));
            assertTrue(response.toString(),response.getBoolean("ok"));
            if(response.getLong("high")>=target)return response;
            Thread.sleep(10);
        }while(System.nanoTime()<end);
        throw new AssertionError("No live event "+target);
    }
    @Test public void okHttpLinkToTestWorker()throws Exception{
        url=System.getenv("TEST_RELAY_URL");
        Assume.assumeTrue(url!=null);
        String device=System.getenv("TEST_DEVICE_URL");
        boolean external=device!=null;
        if(external && device.equals(url)){
            assertTrue(device.matches("https://[a-z0-9-]+[.][a-z0-9-]+[.]workers[.]dev"));
        }else if(external){
            assertTrue(device.matches("https://[a-z0-9-]+[.]trycloudflare[.]com"));
            assertTrue(url.matches("http://127[.]0[.]0[.]1:[0-9]+"));
        }
        byte[] sample=new byte[510000];
        new java.util.Random(310).nextBytes(sample);
        String payload=java.util.Base64.getEncoder().encodeToString(sample);
        var ready=new CountDownLatch(1);
        var ended=new CountDownLatch(1);
        var calls=new AtomicInteger();
        var launching=new CountDownLatch(1);
        var done=new CountDownLatch(1);
        token=Vault.random(32);
        String verifier=Vault.sha(token);
        Bridge service=org.robolectric.Robolectric.buildService(Bridge.class).create().get();
        Wire.Host host=new Wire.Host(){
            public void update(String s){ready.countDown();}
            public void end(String s){ended.countDown();}
            public void execute(JSONObject q,JSONObject out,java.util.function.BooleanSupplier current)throws Exception{
                assertTrue(current.getAsBoolean());calls.incrementAndGet();
                if(PetJournal.handles(q.getString("op"))){
                    service.execute(q,out,current);return;
                }
                out.put("ok",true).put("echo",q.getString("op"));
                if(q.getString("op").equals("launch")){
                    launching.countDown();assertTrue(done.await(8,TimeUnit.SECONDS));
                }
                if(q.getString("op").equals("screen"))out.put("simulatedData",payload);
            }
        };
        try(Wire wire=new Wire(host,external?device:url,System.getenv("TEST_RELAY_KEY"),verifier)){
            long initial=System.nanoTime();
            wire.start();
            assertTrue(ready.await(12,TimeUnit.SECONDS));
            assertTrue(wire.paired());
            long openMs=(System.nanoTime()-initial)/1000000;
            String original=token;
            token=verifier;
            assertEquals("UNAUTHORIZED",post("call",new JSONObject().put("op","status")).getString("error"));
            token=original;
            long first=System.nanoTime();
            JSONObject screen=post("call",new JSONObject().put("op","screen"));
            long payloadMs=(System.nanoTime()-first)/1000000;
            assertEquals("screen",screen.getString("echo"));
            assertEquals(payload,screen.getString("simulatedData"));
            if(external)System.out.println("OKHTTP_PUBLIC_OPEN_MS="+openMs+" OKHTTP_PUBLIC_SIMULATED_680K_MS="+payloadMs);
            for(int j=2;j<=4;j++){
                long start=System.nanoTime();wire.networkChanged();
                for(int i=0;i<340&&wire.connections()<j;i++)Thread.sleep(50);
                assertEquals(j,wire.connections());assertTrue(wire.recoveryMs()>=0);
                assertEquals("status",post("call",new JSONObject().put("op","status")).getString("echo"));
                System.out.println((external?"OKHTTP_PUBLIC_RECONNECT_MS=":"OKHTTP_LOCAL_RECONNECT_MS=")+(System.nanoTime()-start)/1000000);
                assertEquals(j,calls.get());
            }
        }
        // Recreate the transport, verify that the original controller works
        // without pairing again, then end only this local fixture.
        long offlineStart=System.nanoTime();
        if(!external){
            PetJournal.record(service,"poke");PetJournal.record(service,"open");
            PetJournal.record(service,"lift");PetJournal.record(service,"throw");
            PetJournal.record(service,"land");PetJournal.record(service,"rebound");PetJournal.record(service,"open");
        }
        try(Wire restored=new Wire(host,external?device:url,System.getenv("TEST_RELAY_KEY"),verifier)){
            if(!external)restored.streamPet(PetJournal.get(service));
            restored.start();
            for(int i=0;i<340&&restored.connections()<1;i++)Thread.sleep(50);
            assertTrue(restored.paired());
            assertEquals("status",post("call",new JSONObject().put("op","status")).getString("echo"));
            assertEquals(5,calls.get());
            if(!external){
                var live=readLive(7);
                System.out.println("PET_LIVE_REPLAY_MS="+(System.nanoTime()-offlineStart)/1000000);
                assertEquals(7,live.getInt("pending"));assertEquals(7,live.getLong("high"));
                var delivery=new JSONObject().put("op","petSent").put("stream",live.getString("stream"))
                    .put("eventIds",new org.json.JSONArray().put(1).put(4)).put("receipt","LOCAL-FIXTURE-ONLY");
                assertEquals(2,post("call",delivery).getInt("marked"));
                assertTrue(post("call",delivery).getBoolean("duplicate"));
                var marked=readLive(7).getJSONArray("items");
                assertTrue(marked.getJSONObject(0).getLong("sentAt")>0);
                assertTrue(marked.getJSONObject(3).getLong("sentAt")>0);
                assertTrue(marked.getJSONObject(4).isNull("sentAt"));
                assertEquals("poke",live.getJSONArray("items").getJSONObject(0).getString("kind"));
                assertEquals("open",live.getJSONArray("items").getJSONObject(6).getString("kind"));
                ExecutorService slow=Executors.newSingleThreadExecutor();
                try{
                    var task=slow.submit(()->post("call",new JSONObject().put("op","launch").put("pkg","example.test")));
                    assertTrue(launching.await(3,TimeUnit.SECONDS));
                    var diagnostics=post("call",new JSONObject().put("op","status"));
                    assertEquals("launch",diagnostics.getString("queuedBehind"));
                    assertEquals("launch",diagnostics.getString("inFlight"));
                    assertFalse(task.isDone());
                    done.countDown();
                    assertEquals("launch",task.get(3,TimeUnit.SECONDS).getString("echo"));
                    assertEquals(7,calls.get());
                    System.out.println("STATUS_DURING_LAUNCH=verified");
                }finally{done.countDown();slow.shutdownNow();}
                var read=new JSONObject().put("op","petReports").put("limit",1);
                String original=token;
                token=verifier;assertEquals("UNAUTHORIZED",post("call",read).getString("error"));token=original;
                assertEquals("BAD_COMMAND",post("call",new JSONObject().put("op","petReports").put("limit",55)).getString("error"));
                JSONObject page=post("call",read);
                long offlineReadMs=(System.nanoTime()-offlineStart)/1000000;
                assertEquals(2,page.getInt("pending"));assertTrue(page.getBoolean("more"));
                var firstItem=page.getJSONArray("items").getJSONObject(0);
                assertEquals(1,firstItem.getJSONObject("counts").getInt("poke"));
                assertEquals(firstItem.getString("key"),post("call",read).getJSONArray("items").getJSONObject(0).getString("key"));
                String stream=page.getString("stream");
                long id=firstItem.getLong("eventId");
                var next=post("call",new JSONObject().put("op","petReports").put("stream",stream).put("after",id));
                var item=next.getJSONArray("items").getJSONObject(0);
                assertEquals(1,item.getJSONObject("counts").getInt("throw"));
                assertEquals(0,item.getJSONObject("counts").getInt("poke"));
                assertEquals(1,item.getJSONObject("counts").getInt("land"));
                assertEquals(1,item.getJSONObject("counts").getInt("rebound"));
                assertEquals(7,post("call",new JSONObject().put("op","petEvents")).getJSONArray("items").length());
                var ack=new JSONObject().put("op","petAck").put("stream",stream).put("eventId",id).put("receipt","LOCAL-FIXTURE-ONLY");
                assertFalse(post("call",ack).getBoolean("duplicate"));
                assertTrue(post("call",ack).getBoolean("duplicate"));
                assertEquals(1,post("call",read).getInt("pending"));
                long begin=System.nanoTime();
                PetJournal.record(service,"open");
                var timed=post("call",new JSONObject().put("op","petReports").put("stream",stream).put("after",item.getLong("eventId")));
                assertEquals(1,timed.getJSONArray("items").length());
                System.out.println("PET_LOCAL_APPEND_TO_READ_MS="+(System.nanoTime()-begin)/1000000);
                System.out.println("PET_OFFLINE_TO_READ_MS="+offlineReadMs);
                assertEquals(readLive(8).getJSONArray("items").getJSONObject(1).getString("key"),firstItem.getString("key"));
                long liveStart=System.nanoTime();PetJournal.record(service,"poke");
                var pushed=readLive(9);
                System.out.println("PET_LIVE_READ_MS="+(System.nanoTime()-liveStart)/1000000);
                var last=pushed.getJSONArray("items").getJSONObject(8);
                assertEquals("poke",last.getString("kind"));assertEquals(2,last.getInt("ordinal"));
                assertTrue(last.has("receivedAt"));assertEquals(stream+"-9",last.getString("key"));
                for(int i=0;i<200&&PetJournal.get(service).batch()!=null;i++)Thread.sleep(10);
                assertNull(PetJournal.get(service).batch());
                assertEquals(2,post("call",read).getInt("pending"));
                assertEquals(1,post("call",read).getJSONArray("items").getJSONObject(0)
                    .getJSONObject("counts").getInt("throw"));
                System.out.println("PET_CHAT_DELIVERY=NOT_TESTED");
            }
            assertTrue(post("call",new JSONObject().put("op","disconnect")).getBoolean("ok"));
            assertTrue(ended.await(5,TimeUnit.SECONDS));
        }
    }
}
