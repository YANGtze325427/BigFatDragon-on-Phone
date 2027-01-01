import { DurableObject } from "cloudflare:workers";

const headers = {
  "cache-control":"no-store", "referrer-policy":"no-referrer",
  "x-content-type-options":"nosniff",
  "content-security-policy":"default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; object-src 'none'; base-uri 'none'; form-action 'self'",
  "permissions-policy":"camera=(), microphone=(), geolocation=()"
};
const json = (body,status=200) => Response.json(body,{status,headers});
const fail = (error,status) => json({ok:false,error},status);
const enc = new TextEncoder();
async function hash(value) {
  return Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",enc.encode(value))),
    n=>n.toString(16).padStart(2,"0")).join("");
}
function equal(a,b) {
  return !!a && !!b && a.length === b.length
    && crypto.subtle.timingSafeEqual(enc.encode(a),enc.encode(b));
}
const configured=value=>/^(DF1-)?[a-f0-9]{64}$/.test(value||"");
async function authentic(req,value){
  const key=req.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1];
  if(!key)return false;
  return value.startsWith("DF1-") ? equal("DF1-"+await hash(key),value) : equal(key,value);
}
function valid(q) {
  const coord = n => Number.isSafeInteger(n) && n>=0;
  const duration=n=>Number.isSafeInteger(n)&&n>0;
  if(!q || typeof q!=="object" || Array.isArray(q))return false;
  if(q.display!==undefined&&!coord(q.display))return false;
  if(["petReports","petEvents","petAck","petLive","petSent"].includes(q.op)){
    const stream=typeof q.stream==="string"&&/^[a-f0-9]{32}$/.test(q.stream);
    if(q.op==="petSent")return stream&&Array.isArray(q.eventIds)&&q.eventIds.length>0&&
      q.eventIds.every(duration)&&typeof q.receipt==="string"&&
      q.receipt.trim().length>0;
    if(q.op==="petAck")return stream&&duration(q.eventId)&&typeof q.receipt==="string"&&
      q.receipt.trim().length>0;
    return (q.stream===undefined||stream)&&(q.after===undefined||coord(q.after)&&(!q.after||stream))&&
      (q.limit===undefined||duration(q.limit)&&q.limit<=50);
  }
  if(q.op==="clipboard")return q.text===undefined||typeof q.text==="string";
  if(q.op==="files"){
    const action=q.action??"list";
    return ["list","read","write","mkdir","delete"].includes(action)
      && (q.offset===undefined||coord(q.offset))&&(q.length===undefined||coord(q.length))
      && (action==="list"?q.path===undefined||typeof q.path==="string":typeof q.path==="string"&&q.path.length>0)
      && (action!=="write"||typeof q.text==="string"||typeof q.base64==="string");
  }
  if(q.quality!==undefined&&(!coord(q.quality)||q.quality>100))return false;
  if(q.format!==undefined&&!["jpeg","png"].includes(q.format))return false;
  if(["screen","state","ocr","status","mobileProbe","reconnect","disconnect","home","recents","notifications","quickSettings","back"].includes(q.op))return true;
  if(q.op==="launch")return typeof q.pkg==="string"&&/^[a-zA-Z0-9_.]+$/.test(q.pkg)
    && (q.panel===undefined||["wifi","wireless","settings"].includes(q.panel));
  if(q.op==="nodes")return typeof q.frame==="string";
  if(q.op==="text")return typeof q.text==="string"&&(!q.mode||["replace","append","insert"].includes(q.mode));
  if(q.op==="bubble")return typeof q.text==="string"&&q.text.trim().length>0&&(q.messageId===undefined||typeof q.messageId==="string");
  if(q.op==="attention")return (q.text===undefined||typeof q.text==="string")&&(q.mode===undefined||["haptic","strong","notification"].includes(q.mode));
  if(q.op==="taps")return Array.isArray(q.points)&&q.points.length>0&&
    (q.ms===undefined||duration(q.ms))&&q.points.every(pt=>Array.isArray(pt)&&pt.length===2&&pt.every(coord));
  if(q.op==="gesture")return Array.isArray(q.strokes)&&q.strokes.length>0&&q.strokes.every(s=>
    s&&duration(s.ms)&&(s.start===undefined||coord(s.start))&&Array.isArray(s.points)&&s.points.length>0&&
    s.points.every(pt=>Array.isArray(pt)&&pt.length===2&&pt.every(coord)));
  if(!coord(q.x)||!coord(q.y)||(q.ms!==undefined&&!duration(q.ms)))return false;
  return ["tap","hold"].includes(q.op)||(q.op==="swipe"&&coord(q.x2)&&coord(q.y2));
}
function registrations(env){
  const entries=new Map([["personal",env.DEVICE_KEY]]);
  for(const [name,key] of Object.entries(JSON.parse(env.DEVICE_KEYS||"{}"))){
    if(name!=="personal"&&/^[a-zA-Z0-9_-]+$/.test(name)&&configured(key))entries.set(name,key);
  }
  return entries;
}
async function androidPackage(req,assets){
  const url=new URL(req.url);
  const catalog=await assets.fetch(new URL(url.pathname+".index",url).href);
  if(!catalog.ok)return assets.fetch(req);
  const {parts,bytes}=await catalog.json();
  if(!parts)return assets.fetch(req);
  const headers={"content-length":String(bytes)};
  if(req.method==="HEAD")return new Response(null,{headers});
  const {readable,writable}=new FixedLengthStream(bytes);
  // Keep the original APK byte-for-byte. Pipe one asset at a time, without
  // buffering a 50+ MB package in the Worker isolate.
  (async()=>{
    for(let i=0;i<parts;i++){
      const part=await assets.fetch(new URL(url.pathname+".part"+i,url).href);
      if(!part.ok)throw Error("Missing package asset");
      await part.body.pipeTo(writable,{preventClose:i+1<parts});
    }
  })().catch(()=>writable.abort().catch(()=>{}));
  return new Response(readable,{headers});
}
export default {
  async fetch(req,env) {
    const u = new URL(req.url);
    if(u.protocol!=="https:" && !["127.0.0.1","localhost"].includes(u.hostname)) return fail("HTTPS_REQUIRED",400);
    if(u.pathname==="/health") return json({service:"dafeilong",protocol:1,ready:configured(env.DEVICE_KEY),time:Date.now()});
    if(!u.pathname.startsWith("/api/")) {
      const src=/^\/(bridge|practice)\.apk$/.test(u.pathname)?await androidPackage(req,env.ASSETS):await env.ASSETS.fetch(req);
      const out=new Response(src.body,src);
      for(const [k,v] of Object.entries(headers)) out.headers.set(k,v);
      if(u.pathname.endsWith(".apk")) {
        out.headers.set("content-type","application/vnd.android.package-archive");
        out.headers.set("content-disposition","attachment");
      }
      return out;
    }
    const slots=registrations(env);
    let slot=req.headers.get("X-Device")||"personal";
    if(u.search || (req.headers.has("Origin") && req.headers.get("Origin")!==u.origin)) return fail("FORBIDDEN",403);
    if(u.pathname==="/api/device") {
      if(req.method!=="GET" || req.headers.get("Upgrade")?.toLowerCase()!=="websocket") return fail("WSS_REQUIRED",426);
      slot=null;
      for(const [name,key] of slots)if(configured(key)&&await authentic(req,key)){slot=name;break;}
      if(!slot)return fail("UNAUTHORIZED",401);
    } else {
      if(u.pathname!=="/api/call") return fail("NOT_FOUND",404);
      if(req.method!=="POST" || req.headers.get("content-type")?.split(";")[0]!=="application/json") return fail("POST_JSON",415);
      if(!configured(slots.get(slot)))return fail("DEPLOYMENT_NOT_READY",503);
    }
    const forwarded=new Headers(req.headers);
    forwarded.set("X-Device",slot);
    return env.ROOM.getByName(slot).fetch(new Request(req,{headers:forwarded}));
  }
};

export class PhoneRoom extends DurableObject {
  constructor(ctx,env) {
    super(ctx,env);
    this.pending=null;
    this.diagnostics=new Map();
  }
  // A single authenticated device room owns this log. Persist before replying
  // to the handset. The relay stores only action metadata, never screen data.
  journal(){
    const db=this.ctx.storage.sql;
    if(!this.petInit){
      db.exec("CREATE TABLE IF NOT EXISTS pet_head(slot INTEGER PRIMARY KEY, stream TEXT, registration TEXT, control TEXT, high INTEGER, base INTEGER)");
      db.exec("CREATE TABLE IF NOT EXISTS pet_events(id INTEGER PRIMARY KEY, kind TEXT, at INTEGER, ordinal INTEGER, received INTEGER, sent INTEGER DEFAULT 0)");
      this.petInit=true;
    }
    return db;
  }
  receivePet(ws,packet){
    const a=ws.deserializeAttachment(), rows=packet.items;
    if(ws!==this.phone()||!a||!Array.isArray(rows)||!rows.length||rows.length>32||
       !/^[a-f0-9]{32}$/.test(packet.stream)||typeof packet.stream!=="string")return;
    const kinds=["poke","lift","throw","land","rebound","open"];
    for(const [i,r] of rows.entries()){
      if(!r||!kinds.includes(r.kind)||!Number.isSafeInteger(r.eventId)||r.eventId<1||
          !Number.isSafeInteger(r.at)||r.at<0||!Number.isSafeInteger(r.ordinal)||r.ordinal<1||
          (i&&r.eventId!==rows[i-1].eventId+1))return;
    }
    if(packet.through!==rows.at(-1).eventId)return;
    const db=this.journal();
    const ok=this.ctx.storage.transactionSync(()=>{
      let h=db.exec("SELECT * FROM pet_head WHERE slot=1").toArray()[0];
      if(!h||h.stream!==packet.stream||h.registration!==a.registration||h.control!==a.control){
        db.exec("DELETE FROM pet_events");
        const start=rows[0].eventId-1;
        db.exec("INSERT OR REPLACE INTO pet_head VALUES(1,?,?,?,?,?)",packet.stream,a.registration,a.control,start,start);
        h={high:start};
      }
      if(rows[0].eventId>h.high+1)return false;
      const received=Date.now();
      for(const r of rows)if(r.eventId>h.high)
        db.exec("INSERT INTO pet_events(id,kind,at,ordinal,received) VALUES(?,?,?,?,?)",r.eventId,r.kind,r.at,r.ordinal,received);
      if(packet.through>h.high)db.exec("UPDATE pet_head SET high=? WHERE slot=1",packet.through);
      return true;
    });
    if(ok)ws.send(JSON.stringify({op:"petStored",stream:packet.stream,through:packet.through}));
  }
  historicalCombo(registration,control){
    const db=this.journal();
    const h=db.exec("SELECT stream FROM pet_head WHERE slot=1 AND registration=? AND control=?",registration,control).toArray()[0];
    if(!h)return null;
    // Segment the original ordered events at every ground contact.
    const best=db.exec(`WITH segments AS (
      SELECT id,kind,SUM(CASE WHEN kind IN ('land','rebound') THEN 1 ELSE 0 END) OVER (ORDER BY id) AS round
      FROM pet_events
    ), totals AS (
      SELECT COUNT(*) AS combo, MAX(id) AS last FROM segments WHERE kind='throw' GROUP BY round
      ORDER BY combo DESC,last ASC LIMIT 1
    ) SELECT combo AS best,at AS achievedAt FROM totals JOIN pet_events ON id=last`).toArray()[0];
    return best?{stream:h.stream,...best}:null;
  }
  livePet(a,q){
    const db=this.journal();
    const h=db.exec("SELECT * FROM pet_head WHERE slot=1").toArray()[0];
    if(!h||h.registration!==a.registration||h.control!==a.control){
      if(q.stream)return fail("PET_STREAM_CHANGED",409);
      return json({ok:true,stream:null,items:[],next:0,high:0,pending:0,more:false});
    }
    if(q.stream&&h.stream!==q.stream)return fail("PET_STREAM_CHANGED",409);
    if(q.op==="petSent"){
      // Only the listed actions were actually mentioned. Opening reports use
      // a separate journal and never depend on delivery or read state here.
      const ids=[...new Set(q.eventIds)];
      const rows=ids.map(id=>db.exec("SELECT kind,sent FROM pet_events WHERE id=?",id).toArray()[0]);
      if(rows.some(r=>!r||r.kind==="open"))return fail("PET_ACTION_REQUIRED",409);
      const now=Date.now();
      let added=0;
      this.ctx.storage.transactionSync(()=>{
        for(const [i,id] of ids.entries())if(!rows[i].sent){
          db.exec("UPDATE pet_events SET sent=? WHERE id=?",now,id);added++;
        }
      });
      return json({ok:true,stream:h.stream,marked:added,duplicate:added===0});
    }
    const cursor=Math.max(h.base,q.after||0);
    if(cursor>h.high)return fail("PET_CURSOR_AHEAD",409);
    const items=db.exec("SELECT * FROM pet_events WHERE id>? ORDER BY id LIMIT ?",cursor,q.limit??40)
      .toArray().map(r=>({eventId:r.id,key:h.stream+"-"+r.id,at:r.at,kind:r.kind,ordinal:r.ordinal,receivedAt:r.received,sentAt:r.sent||null}));
    const next=items.at(-1)?.eventId??cursor;
    return json({ok:true,stream:h.stream,high:h.high,pending:h.high-cursor,
                 next,more:h.high>next,items,now:Date.now()});
  }
  phone() { return this.ctx.getWebSockets("device").find(s=>s.readyState===1); }
  async fetch(req) {
    const path=new URL(req.url).pathname;
    const registration=await hash(registrations(this.env).get(req.headers.get("X-Device")||"personal")||"");
    if(path==="/api/device") {
      const control=req.headers.get("X-Control")||"";
      if(!/^[0-9a-f]{64}$/.test(control) || req.headers.has("X-Pair")) return fail("SESSION_REQUIRED",400);
      for(const old of this.ctx.getWebSockets("device")) {
        this.drop(old); old.close(4001,"replaced");
      }
      const [client,phone]=Object.values(new WebSocketPair());
      this.ctx.acceptWebSocket(phone,["device"]);
      phone.serializeAttachment({control,registration});
      const petCombo=req.headers.get("X-Combo-History")==="1"?this.historicalCombo(registration,control):null;
      phone.send(JSON.stringify({op:"hello",time:Date.now(),petProtocol:1,petCombo}));
      return new Response(null,{status:101,webSocket:client});
    }
    let body;
    try {body=await req.json()} catch {return fail("BAD_JSON",400)}
    if(!valid(body))return fail("BAD_COMMAND",400);
    const key=req.headers.get("authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1]||"";
    const digest=await hash(key);
    const phone=this.phone();
    if(!phone)return fail("OFFLINE",503);
    const a=phone.deserializeAttachment();
    if(!equal(a.registration,registration)){
      this.drop(phone);phone.close(4003,"registration changed");return fail("OFFLINE",503);
    }
    if(!equal(digest,a.control)){
      return fail("UNAUTHORIZED",401);
    }
    if(body.op==="petLive"||body.op==="petSent")return this.livePet(a,body);
    // Status and journal reads cannot invalidate a frame. Correlate them
    // separately so a stalled Android action cannot block diagnostics.
    if(["status","petReports","petEvents"].includes(body.op)){
      const id=crypto.randomUUID();
      return new Promise(resolve=>{
        const timer=setTimeout(()=>this.finishStatus(id,fail("STATUS_TIMEOUT",504)),15000);
        this.diagnostics.set(id,{phone,resolve,timer});
        try{phone.send(JSON.stringify({op:body.op,id,stream:body.stream,after:body.after,limit:body.limit}))}
        catch{this.drop(phone)}
      });
    }
    // Wait in arrival order on this device, then re-check the same link and
    // authority. A queued action never migrates to a replacement connection.
    while(this.pending){
      const proceed=await this.pending.finished;
      if(!proceed)return fail("OFFLINE",503);
      if(this.phone()!==phone||phone.readyState!==1)return fail("OFFLINE",503);
      const live=phone.deserializeAttachment();
      if(!equal(digest,live.control))return fail("UNAUTHORIZED",401);
    }
    const id=crypto.randomUUID();
    // Only a paired controller on an idle link may request a transport restart.
    // No command is queued on the phone. The handset reconnects with its own credentials.
    if(body.op==="reconnect"){
      phone.close(4002,"reconnect");
      return json({ok:true,id,feedback:"reconnect_requested"});
    }
    return new Promise(resolve=>{
      let release;
      const finished=new Promise(done=>{release=done});
      this.pending={phone,id,resolve,release,finished,start:Date.now(),op:body.op,display:body.display,format:body.format,quality:body.quality,back:body.op==="back"};
      try {phone.send(JSON.stringify({...body,id,deadline:Number.MAX_SAFE_INTEGER}))}
      catch {this.drop(phone)}
    });
  }
  done(id,response) {
    if(this.pending?.id!==id)return;
    const p=this.pending;this.pending=null;
    if(p.refreshId&&response.status>=500)response=json({id,ok:true,feedback:"back_accepted",
      systemFeedback:"back_accepted",dispatched:true,observation:"failed",observationError:"RESULT_UNKNOWN",outcome:"unknown"});
    p.resolve(response);p.release(response.status<500);
  }
  finishStatus(id,response){
    const d=this.diagnostics.get(id);
    if(!d)return;
    this.diagnostics.delete(id);clearTimeout(d.timer);d.resolve(response);
  }
  drop(ws) {
    for(const [id,d] of this.diagnostics)if(d.phone===ws)this.finishStatus(id,fail("OFFLINE",503));
    if(this.pending?.phone===ws)this.done(this.pending.id,fail("RESULT_UNKNOWN",502));
  }
  async webSocketMessage(ws,msg) {
    if(typeof msg!=="string"){this.drop(ws);ws.close(1009,"bad frame");return}
    let result;
    try { result=JSON.parse(msg) }catch{return}
    const p=this.pending;
    if(result?.op==="petPush"){this.receivePet(ws,result);return;}
    const status=this.diagnostics.get(result?.id);
    if(status&&ws===status.phone&&typeof result?.ok==="boolean"){
      if(p&&p.phone===ws){
        result.queuedBehind=p.op;
        result.pendingMs=Date.now()-p.start;
      }
      this.finishStatus(result.id,json(result));return;
    }
    if(!p || ws!==p.phone || result?.id!==(p.refreshId||p.id) || typeof result.ok!=="boolean")return;
    // On Xiaomi the old activity can still mask most of the new one after Back.
    // Keep the transaction exclusive and refresh just the picture, never the action.
    if(p.back&&!p.refreshId&&result.ok&&result.feedback==="back_accepted"&&!result.observationError){
      p.refreshId=crypto.randomUUID();
      p.backMs=result.deviceMs||0;
      p.capture={display:p.display,format:p.format,quality:p.quality};
      await new Promise(resolve=>setTimeout(resolve,350));
      if(this.pending!==p)return;
      try{ws.send(JSON.stringify({op:"screen",...p.capture,id:p.refreshId,deadline:Number.MAX_SAFE_INTEGER}));}
      catch{this.drop(ws)}
      return;
    }
    if(p.refreshId){
      const refreshed=result;
      result={...refreshed,id:p.id,feedback:"back_accepted",systemFeedback:"back_accepted",dispatched:true,ok:true};
      if(!refreshed.ok){
        // The first view is obsolete, but Back has already reached Android.
        result.observation="failed";result.observationError=refreshed.error;
        for(const k of ["frame","nodes","jpeg","png","pkg","error","stableCapture"])delete result[k];
      }else delete result.observationError;
      result.deviceMs=(result.deviceMs||0)+p.backMs;
      result.refreshedAfterBack=true;
    }
    this.done(p.id,json(result));
  }
  webSocketClose(ws) {this.drop(ws)}
  webSocketError(ws) {this.drop(ws)}
}
