import test from "node:test";
import assert from "node:assert/strict";
import {createHash,randomBytes} from "node:crypto";
import {once} from "node:events";
import {spawn} from "node:child_process";
import {readFileSync,writeFileSync,mkdirSync,copyFileSync,mkdtempSync,rmSync} from "node:fs";
import {tmpdir} from "node:os";
import {join} from "node:path";
import {Miniflare,convertV4MiniflareOptions} from "miniflare";
import WebSocket from "ws";
import {setTimeout as sleep} from "node:timers/promises";

const second=randomBytes(32).toString("hex");
const key=randomBytes(32).toString("hex"),code=randomBytes(8).toString("hex").toUpperCase(),token=randomBytes(32).toString("hex");
const hash=v=>createHash("sha256").update(v).digest("hex");
const mf=new Miniflare(convertV4MiniflareOptions({host:"127.0.0.1",workers:[{name:"bridge",modules:true,scriptPath:"worker.mjs",
  compatibilityDate:"2026-03-01",bindings:{DEVICE_KEY:key,DEVICE_KEYS:JSON.stringify({tablet:"DF1-"+hash(second)})},
  durableObjects:{ROOM:{className:"PhoneRoom",useSQLite:true}},
  serviceBindings:{ASSETS:async req=>{
    const file=new URL(req.url).pathname;
    if(file==="/bridge.apk.index")return Response.json({parts:2,bytes:7});
    if(file==="/bridge.apk.part0")return new Response("abc");
    if(file==="/bridge.apk.part1")return new Response("defg");
    const types={"/":"text/html","/style.css":"text/css","/desk.js":"text/javascript","/practice.js":"text/javascript"};
    if(!types[file])return new Response("",{status:404});
    return new Response(readFileSync("./public"+(file==="/" ? "/index.html":file)),{headers:{"Content-Type":types[file]+"; charset=utf-8"}});
  }}}]}));
const origin=(await mf.ready).origin;
test.after(()=>mf.dispose());
async function post(payload,bearer=token,path="/api/call",extra={}){
  const res=await fetch(origin+path,{method:"POST",body:JSON.stringify(payload),
    headers:{"content-type":"application/json",authorization:"Bearer "+bearer,...extra}});
  const body=await res.text();
  try{return {status:res.status,...JSON.parse(body)}}catch{throw Error(body.slice(0,500))}
}
const pair=(v=code)=>post({code:v},"","/api/pair");
const frame="testFrame0001";
const facts={model:"SIMULATED",api:36,connections:1,allowed:["demo.app","cn.dafeilong.practice"],remainingSeconds:900};
const sample={frame,pkg:"demo.app",nodes:[{text:"hello",bounds:[0,0,100,100]}],width:649,height:1440,rotation:0,jpeg:"/9j/2Q=="};
let dropRefresh=false;
let ws,seen=[],practiceMode=false,typed="",confirmed=false,scrolled=false,large=false;
function mockPage(q){
  if(large)return {...sample,jpeg:"a".repeat(680000)};
  if(q.op==="launch"&&q.pkg==="cn.dafeilong.practice")practiceMode=true;
  if(!practiceMode)return sample;
  if(q.op==="text")typed=q.text;
  if(q.op==="tap"&&q.y===220)confirmed=true;
  if(q.op==="swipe"&&q.y>q.y2)scrolled=true;
  return {...sample,pkg:"cn.dafeilong.practice",nodes:[
    {editable:true,focused:true,text:typed,bounds:[10,80,90,120]},
    {text:"确认文字",bounds:[10,200,90,240]},
    ...(confirmed?[{text:"已确认 "+typed,bounds:[5,255,90,280]}]:[]),
    ...(confirmed&&scrolled?[{text:"验收完成 "+typed,bounds:[5,900,400,1050]}]:[])]};
}
async function attach(site=origin,credential=key){
  const s=new WebSocket(site.replace(/^http/,"ws")+"/api/device",{closeTimeout:1000,headers:{
    Authorization:"Bearer "+credential,"X-Control":hash(token)
  }});
  const first=once(s,"message",{signal:AbortSignal.timeout(16000)});
  s.on("message",raw=>{
    const q=JSON.parse(raw);
    if(q.op==="hello")return;
    seen.push(q);
    if(q.op==="text" && q.text==="DROP")return;
    if(q.op==="back"&&q.frame==="beforeBackTest"){
      s.send(JSON.stringify({id:q.id,ok:true,feedback:"back_accepted",frame:"transition",...facts}));return;
    }
    if(q.op==="screen"&&dropRefresh){
      dropRefresh=false;
      s.send(JSON.stringify({id:q.id,ok:false,error:"OUTSIDE_SCOPE",...facts}));return;
    }
    if(site===origin&&practiceMode&&q.op==="tap"&&q.y===100){
      s.send(JSON.stringify({id:q.id,ok:false,feedback:"gesture_completed",error:"WINDOW_CHANGED",...facts}));return;
    }
    if(q.op==="state"&&!facts.allowed.length){
      s.send(JSON.stringify({id:q.id,ok:false,error:"OUTSIDE_SCOPE",...facts}));return;
    }
    s.send(JSON.stringify({id:q.id,ok:true,...(q.op==="status"?facts:{...facts,...mockPage(q),feedback:q.op+"-ok"})}));
  });
  const [raw]=await first;
  assert.equal(JSON.parse(raw).op,"hello");ws=s;
}
function exec(command,args,env={},input=""){
  return new Promise((resolve,reject)=>{
    const child=spawn(command,args,{env:{...process.env,...env},windowsHide:true});
    let out="",err="";
    child.stdout.on("data",s=>out+=s);child.stderr.on("data",s=>err+=s);
    child.on("error",reject);child.on("exit",rc=>rc?reject(Error(err+out)):resolve(out));
    child.stdin.end(input);
  });
}
test("health, non-caching UI, authentication and origin isolation",async()=>{
  assert.equal((await (await fetch(origin+"/health")).json()).ready,true);
  assert.equal((await fetch(origin+"/")).headers.get("cache-control"),"no-store");
  assert.equal((await post({op:"status"})).error,"OFFLINE");
  assert.equal((await post({op:"status"},token,"/api/call",{Origin:"https://untrusted.invalid"})).status,403);
  const bad=new WebSocket(origin.replace("http","ws")+"/api/device");
  const [,res]=await once(bad,"unexpected-response");
  assert.equal(res.statusCode,401);res.resume();bad.terminate();bad.on("error",()=>{});
});
test("one streamed Android download",async()=>{
  const result=await fetch(origin+"/bridge.apk");
  assert.equal(result.headers.get("content-length"),"7");
  assert.equal(await result.text(),"abcdefg");
});
test("deployment probe binds, exchanges three responses, releases room",async()=>{
  const {probe}=await import("./probe.mjs");
  const result=await probe(origin,key);
  assert.equal(result.removed,true);assert.equal(result.roundTripMs.length,3);
});
test("phone enrollment accepts the local secret and rejects copied fingerprints",async()=>{
  const secret=randomBytes(32).toString("hex"),fingerprint=hash(secret);
  const enrolled=new Miniflare(convertV4MiniflareOptions({host:"127.0.0.1",workers:[{
    name:"enrollment",modules:true,scriptPath:"worker.mjs",compatibilityDate:"2026-03-01",
    bindings:{DEVICE_KEY:"DF1-"+fingerprint},durableObjects:{ROOM:{className:"PhoneRoom",useSQLite:true}}}]}));
  try{
    const site=(await enrolled.ready).origin;
    for(const guess of [fingerprint,"DF1-"+fingerprint,key]){
      const s=new WebSocket(site.replace("http","ws")+"/api/device",{headers:{
        Authorization:"Bearer "+guess,"X-Control":hash(token)}});
      const [,r]=await once(s,"unexpected-response");assert.equal(r.statusCode,401);
      s.on("error",()=>{});r.resume();s.terminate();
    }
    const {probe}=await import("./probe.mjs");
    assert.equal((await probe(site,secret)).removed,true);
  }finally{await enrolled.dispose()}
});
test("code endpoint removed, verifier is not a bearer, commands validated",async()=>{
  await attach();
  assert.equal((await pair()).status,404);
  assert.equal((await post({op:"screen"},hash(token))).status,401);
  assert.equal((await post({op:"status"})).ok,true);
  assert.equal((await post({op:"state"},"0".repeat(64))).status,401);
  assert.equal((await post({op:"mobileProbe"},"0".repeat(64))).status,401);
  assert.equal((await post({op:"mobileProbe"})).ok,true);
  assert.equal((await post({op:"attention"},"0".repeat(64))).status,401);
  assert.equal((await post({op:"attention",text:"Tap Update"})).ok,true);
  assert.equal((await post({op:"attention",text:123})).status,400);
  assert.equal((await post({op:"attention",mode:"strong"})).ok,true);
  assert.equal((await post({op:"attention",mode:"unknown"})).status,400);
  assert.equal((await post({op:"bubble",text:"Hello",messageId:"message-1"},"0".repeat(64))).status,401);
  assert.equal((await post({op:"bubble",text:"Hello",messageId:"message-1"})).ok,true);
  assert.equal((await post({op:"bubble",text:""})).status,400);

  assert.equal((await post({op:"launch",pkg:"com.android.settings",panel:"other"})).status,400);
  assert.equal((await post({op:"launch",pkg:"com.android.settings",panel:"wifi"})).ok,true);
  assert.equal(seen.at(-1).panel,"wifi");
  for(const req of [{op:"tap",x:2},{op:"tap",x:-1,y:1,frame},{op:"shell"},{op:"text",text:5,frame},{op:"taps",points:[]},{op:"taps",points:[[1,-1]]},{op:"taps",points:[[1,2,3]]}]){
    assert.equal((await post(req)).status,400);
  }
  assert.equal((await post({op:"screen"})).frame,frame);
  for(const req of [{op:"files",action:"write",path:"foo"},{op:"files",action:"read",path:"foo",length:-1}])
    assert.equal((await post(req)).status,400);
  for(const q of [{op:"clipboard",text:"测试"},{op:"files",action:"write",path:"foo",text:"foo"},{op:"ocr",display:1},
    {op:"screen",format:"png",display:0},{op:"tap",x:2,y:1,ms:8},{op:"text",mode:"insert",text:"测".repeat(6000)},
    {op:"taps",points:[[2,1],[10,20],[2,1]],ms:70},{op:"hold",x:10,y:10,ms:2500},{op:"swipe",x:1,y:2,x2:10,y2:20,ms:3000},
    {op:"gesture",strokes:[{ms:300,points:[[10,20],[60,30],[50,80]]},{ms:300,points:[[80,80],[90,90]]}]}])
    assert.equal((await post(q)).ok,true);
  assert.ok((await Promise.all(Array.from({length:5},()=>post({op:"status"})))).every(r=>r.ok));
});
test("independent device rooms and command routing",async()=>{
  const primary=ws;
  await attach(origin,second);
  try{
    assert.equal((await post({op:"status"},token,"/api/call",{"X-Device":"tablet"})).ok,true);
    assert.equal((await post({op:"status"})).ok,true);
    assert.equal((await post({op:"status"},token,"/api/call",{"X-Device":"unknown"})).status,503);
  }finally{
    const closed=once(ws,"close");ws.close();await closed;ws=primary;
  }
  assert.equal((await post({op:"status"},token,"/api/call",{"X-Device":"tablet"})).error,"OFFLINE");
  assert.equal((await post({op:"status"})).ok,true);
});
test("duplicate replies, repeated deliberate taps and late results stay independent",async()=>{
  const start=seen.length;
  for(let i=0;i<2;i++){
    const result=await post({op:"tap",x:112,y:115});
    assert.equal(result.ok,true);
    ws.send(JSON.stringify({id:result.id,ok:false,error:"LATE_RESPONSE"}));
  }
  const group=seen.slice(start).filter(q=>q.op==="tap");
  assert.equal(group.length,2);
  assert.notEqual(group[0].id,group[1].id);
  assert.equal((await post({op:"status"})).ok,true);
});
test("disconnect during mutation: no replay and no late acknowledgement",async()=>{
  const pending=post({op:"text",frame,text:"DROP"});
  for(let i=0;i<50 && seen.at(-1)?.text!=="DROP";i++)await sleep(15);
  const original=seen.at(-1);
  assert.equal(original.text,"DROP");
  const diag=await post({op:"status"});
  assert.equal(diag.ok,true);assert.equal(diag.queuedBehind,"text");
  assert.ok(diag.pendingMs>=0);
  const waiting=post({op:"state"});
  await sleep(60);
  assert.equal(seen.at(-1).op,"status");
  ws.send(JSON.stringify({id:"other",ok:true}));
  ws.terminate();
  assert.equal((await pending).error,"RESULT_UNKNOWN");
  assert.equal((await waiting).error,"OFFLINE");
  const start=performance.now();
  await attach();
  assert.equal((await post({op:"status"})).ok,true);
  console.log("LOCAL_MOCK_REATTACH_MS",Math.round(performance.now()-start));
  assert.equal(seen.filter(q=>q.text==="DROP").length,1);
});
test("back refreshes after animation without repeating the gesture",async()=>{
  await attach();
  const start=seen.length;
  const r=await post({op:"back",frame:"beforeBackTest"});
  assert.equal(r.frame,frame);
  assert.equal(r.feedback,"back_accepted");
  assert.equal(r.refreshedAfterBack,true);
  assert.equal(r.id,seen[start].id);
  assert.notEqual(seen[start].id,seen[start+1].id);
  assert.deepEqual(seen.slice(start).map(q=>q.op),["back","screen"]);
});
test("a failed post-Back observation preserves the accepted action",async()=>{
  dropRefresh=true;
  const start=seen.length;
  const r=await post({op:"back",frame:"beforeBackTest"});
  assert.equal(r.ok,true);assert.equal(r.dispatched,true);
  assert.equal(r.observationError,"OUTSIDE_SCOPE");assert.equal(r.frame,undefined);
  assert.deepEqual(seen.slice(start).map(q=>q.op),["back","screen"]);
});
test("paired reconnect restarts only the transport",async()=>{
  await attach();
  assert.equal((await post({op:"reconnect"},"0".repeat(64))).status,401);
  const closed=once(ws,"close",{signal:AbortSignal.timeout(3000)});
  assert.equal((await post({op:"reconnect"})).feedback,"reconnect_requested");
  assert.equal((await closed)[0],4002);
  assert.equal((await post({op:"status"})).error,"OFFLINE");
  await attach();
  assert.equal((await post({op:"status"})).ok,true);
  assert.equal(seen.filter(q=>q.op==="reconnect").length,0);
});
async function exercisePython(site,bearer=token){
  const commands=[{method:"initialize"},{method:"tools/list"},
    ...[["screen",{}],["verify",{contains:"hello"}],["verify",{contains:"not-found"}],["tap",{frame,x:5,y:10}],
      ["swipe",{frame,x:5,y:180,x2:5,y2:2}],["text",{frame,text:"汉字"}],["back",{frame}],["launch",{pkg:"demo.app"}]]
    .map(([name,args])=>({method:"tools/call",params:{name,arguments:args}}))];
  const input=commands.map((v,id)=>JSON.stringify({...v,id,jsonrpc:"2.0"})).join("\n")+"\n";
  const r=(await exec("python",["../cloud/bridge.py","mcp"],{BRIDGE_TOKEN:bearer,BRIDGE_URL:site,PYTHONUTF8:"1"},input)).trim().split("\n").map(s=>JSON.parse(s).result);
  assert.ok(r[1].tools.some(t=>t.name==="reconnect"));assert.equal(r[2].content[1].type,"image");
  assert.equal(r[3].isError,false);assert.equal(r[4].isError,true);
  assert.ok(r.slice(5).every(x=>!x.isError));
  assert.equal(seen.find(q=>q.text==="汉字").op,"text");
  if(site!==origin)console.log("PUBLIC_MCP_SIMULATED",JSON.stringify({tools:r[1].tools.length,readImage:true,
    verifySuccess:!r[3].isError,verifyMismatch:r[4].isError,calls:commands.slice(2).map(q=>q.params.name)}));
}
test("Python client and MCP stdio including verify, text and image blocks",async()=>{
  await exercisePython(origin);
  large=true;
  const latencies=[];
  for(let n=0;n<10;n++){
    const start=performance.now(),r=await post({op:"screen"});
    assert.equal(r.jpeg.length,680000);latencies.push(Math.round(performance.now()-start));
  }
  console.log("LOCAL_680KB_CHAR_MS",JSON.stringify(latencies));
  large=false;
  ws.close();
});
test("two independent CLI tasks reuse one bound controller without flags",async()=>{
  const root=mkdtempSync(join(tmpdir(),"bridge-fixture-"));
  const start=seen.length;
  try{
    mkdirSync(join(root,".private"));mkdirSync(join(root,"cloud"));
    copyFileSync("../cloud/bridge.py",join(root,"cloud","bridge.py"));
    writeFileSync(join(root,".private","controller.session"),JSON.stringify({origin,device:"personal",token}),{mode:0o600});
    for(let i=0;i<2;i++){
      await attach();
      const state=JSON.parse(await exec(process.platform==="win32"?"python":"python3",[join(root,"cloud","bridge.py"),"status"]));
      assert.equal(state.model,"SIMULATED");
      ws.close();await once(ws,"close");
    }
    assert.deepEqual(seen.slice(start).map(q=>q.op),["status","status"]);
  }finally{rmSync(root,{recursive:true,force:true});}
});
async function useController(page,site){
  assert.equal(await page.locator("#code").count(),0);
  await page.setInputFiles("#import",{name:"controller.session",mimeType:"application/json",
    buffer:Buffer.from(JSON.stringify({origin:site,device:"personal",token}))});
}
test("bound browser reopens without code and exports to another client",{skip:!process.env.TEST_CHROME},async()=>{
  const {chromium}=await import("playwright-core");
  const browser=await chromium.launch({executablePath:process.env.TEST_CHROME,headless:true});
  await attach();
  try{
    const context=await browser.newContext();
    const page=await context.newPage();
    page.setDefaultTimeout(9000);
    const start=seen.length;
    await page.goto(origin);
    await useController(page,origin);
    await page.waitForFunction(()=>document.querySelector("#apps").value==="demo.app");
    assert.equal((await pair()).status,404);
    await page.close();
    const next=await context.newPage();next.setDefaultTimeout(9000);
    await next.goto(origin);await next.waitForSelector("#work");
    assert.equal(await next.inputValue("#apps"),"demo.app");
    assert.deepEqual(seen.slice(start).map(q=>q.op),["status","status"]);
    await next.getByText("换控制端",{exact:true}).click();
    const saving=next.waitForEvent("download");
    await next.click("#export");
    const sessionPath=await (await saving).path();
    const saved=JSON.parse(readFileSync(sessionPath,"utf8"));
    assert.equal(saved.origin,origin);
    assert.equal(saved.device,"personal");
    const other=await browser.newPage();
    await other.goto(origin);
    await other.setInputFiles("#import",sessionPath);
    await other.waitForSelector("#work");
    assert.deepEqual(seen.slice(start).map(q=>q.op),["status","status","status"]);
    await other.close();
  }finally{ws.close();await browser.close();}
});
test("fresh browser session against workerd and simulated phone",{skip:!process.env.TEST_CHROME},async()=>{
  const {chromium}=await import("playwright-core");
  const site=process.env.TEST_PUBLIC_BROWSER||origin;
  if(site!==origin){
    assert.match(site,/^https:\/\/[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/);
    const check=await fetch(site+"/api/call",{method:"POST",redirect:"error",signal:AbortSignal.timeout(12000),
      headers:{"Content-Type":"application/json"},body:'{"op":"status"}'});
    assert.equal(check.status,503);assert.equal((await check.json()).error,"OFFLINE");
    const credential=readFileSync(0,"utf8").trim();
    if(!/^[0-9a-f]{64}$/.test(credential))throw Error("Missing test registration");
    await attach(site,credential);
  }else await attach();
  const browser=await chromium.launch({executablePath:process.env.TEST_CHROME,headless:true});
  try{
    const page=await browser.newPage({viewport:{width:1100,height:780}});
    page.setDefaultTimeout(site===origin?6500:22000);
    const errors=[];page.on("pageerror",e=>errors.push(e.message));
    await page.goto(site);
    sample.jpeg=await page.evaluate(()=>{
      const canvas=document.createElement("canvas");canvas.width=649;canvas.height=1440;
      const c=canvas.getContext("2d");c.fillStyle="#f1f8ee";c.fillRect(0,0,649,1440);
      c.fillStyle="#163635";c.font="bold 36px sans-serif";c.fillText("SIMULATED",100,240);
      return canvas.toDataURL("image/jpeg").split(",")[1];
    });
    await page.waitForFunction(()=>document.querySelector("#live").textContent==="中继就绪");
    if(process.env.TEST_SHOTS)await page.screenshot({path:"../dist/gate.png"});
    await useController(page,site);
    await page.waitForFunction(()=>document.querySelector("#apps").value==="demo.app");
    if(site!==origin)await exercisePython(site,token);
    await page.click("#launch");await page.waitForFunction(()=>document.querySelector("#tree").textContent.includes("hello"));
    await page.waitForFunction(()=>document.querySelector("#image").naturalWidth===649);
    if(process.env.TEST_SHOTS)await page.screenshot({path:"../dist/controller.png",fullPage:true});
    const box=await page.locator("#image").boundingBox();
    await page.mouse.click(box.x+box.width*.5,box.y+box.height*.25);
    await page.waitForFunction(()=>document.querySelector("#result").textContent.includes("tap-ok"));
    assert.ok(Math.abs(seen.at(-1).x-324)<4 && Math.abs(seen.at(-1).y-360)<4);
    await page.mouse.move(box.x+box.width*.5,box.y+box.height*.8);await page.mouse.down();
    await page.mouse.move(box.x+box.width*.5,box.y+box.height*.2,{steps:6});await page.mouse.up();
    await page.waitForFunction(()=>document.querySelector("#result").textContent.includes("swipe-ok"));
    assert.ok(Math.abs(seen.at(-1).y2-288)<4 && Math.abs(seen.at(-1).y-1152)<4);
    await page.fill("#text","示例");await page.click("#input button");await page.waitForFunction(()=>document.querySelector("#result").textContent.includes("text-ok"));
    assert.equal(seen.at(-1).text,"示例");assert.equal(seen.at(-1).frame,frame);
    if(site===origin){
      const allowed=facts.allowed, pairs=seen.filter(q=>q.op==="pair").length;
      async function refresh(next){
        facts.allowed=next;
        const response=page.waitForResponse(r=>r.url()===origin+"/api/call");
        await page.click("#state");await response;
        await page.waitForSelector("#state:enabled");
      }
      const beforeSleep=seen.length;
      facts.screenPaused=true;
      await page.evaluate(()=>window.dispatchEvent(new Event("online")));
      await page.waitForFunction(()=>document.querySelector("#network").textContent.includes("解锁后继续"));
      assert.ok(await page.isHidden("#image"));
      facts.screenPaused=false;facts.accessibilityReady=false;
      await page.evaluate(()=>window.dispatchEvent(new Event("online")));
      await page.waitForFunction(()=>document.querySelector("#network").textContent.includes("无障碍重连中"));
      assert.ok(await page.isHidden("#image"));
      facts.accessibilityReady=true;
      await page.evaluate(()=>window.dispatchEvent(new Event("online")));
      await page.waitForFunction(()=>document.querySelector("#image").naturalWidth===649);
      assert.deepEqual(seen.slice(beforeSleep).map(q=>q.op),["status","status","status","screen"]);
      await page.selectOption("#apps","cn.dafeilong.practice");
      await refresh([...allowed,"another.app"]);
      assert.equal(await page.inputValue("#apps"),"cn.dafeilong.practice");
      await refresh([]);
      assert.ok(await page.isDisabled("#launch"));assert.ok(await page.isHidden("#image"));
      assert.equal(await page.innerText("#tree"),"");
      await refresh(allowed);
      assert.ok(await page.isEnabled("#launch"));
      assert.equal(seen.filter(q=>q.op==="pair").length,pairs);
    }
    await page.getByText("验收记录",{exact:true}).click();
    await page.check("#keep");
    const boardStart=seen.length;
    await page.click("#practice");
    await page.waitForFunction(()=>document.querySelector("#proof").textContent.startsWith("已读回"));
    assert.ok(scrolled&&confirmed&&typed.startsWith("飞龙"));
    if(site===origin)assert.deepEqual(seen.slice(boardStart).map(q=>q.op),
      ["launch","screen","tap","screen","text","tap","screen","swipe","screen"]);
    const download=page.waitForEvent("download");
    await page.click("#save");
    const saved=await download;
    const raw=readFileSync(await saved.path(),"utf8");
    assert.ok(!raw.includes(token)&&!raw.includes(code));
    const evidence=JSON.parse(raw);
    assert.equal(evidence.boardProof.jpeg,sample.jpeg);
    assert.equal(evidence.history.at(-1).verified,typed);
    assert.ok(evidence.history.some(x=>x.model==="SIMULATED"));
    if(site!==origin){
      if(process.env.TEST_SHOTS)await saved.saveAs("../dist/simulated-bridge-evidence.json");
      const msg=await page.locator("#proof").innerText();
      assert.ok(msg.includes(typed));
      console.log("PUBLIC_BROWSER_SIMULATED",JSON.stringify({at:new Date().toISOString(),site,
        actions:seen.map(x=>x.op),proof:msg,simulated:true}));
    }
    await page.setViewportSize({width:380,height:830});
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
    await page.click("#end");await page.waitForSelector("#gate");assert.deepEqual(errors,[]);
  }finally{await browser.close();ws.close()}
});
test.after(()=>ws?.terminate());


test("real-time pet uploads persist per authenticated room, reconnect, deduplicate and resume",async()=>{
  const stream="c".repeat(32);
  const connect=async()=>{
    const s=new WebSocket(origin.replace("http","ws")+"/api/device",{closeTimeout:1000,headers:{
      Authorization:"Bearer "+key,"X-Control":hash(token),"X-Combo-History":"1"}});
    const [hello]=await once(s,"message",{signal:AbortSignal.timeout(4000)});
    const packet=JSON.parse(hello);assert.equal(packet.petProtocol,1);s.petCombo=packet.petCombo;return s;
  };
  let s=await connect();
  const send=async items=>{
    const response=once(s,"message",{signal:AbortSignal.timeout(4000)});
    s.send(JSON.stringify({op:"petPush",stream,items,through:items.at(-1).eventId}));
    const [raw]=await response;
    assert.deepEqual(JSON.parse(raw),{op:"petStored",stream,through:items.at(-1).eventId});
  };
  try{
    const items=["poke","lift","throw","land","rebound","open"].map((kind,i)=>({eventId:i+1,kind,at:Date.now(),ordinal:1}));
    await send(items.slice(0,3));await send(items.slice(0,3));
    assert.equal((await post({op:"petLive"},hash(token))).error,"UNAUTHORIZED");
    const p=await post({op:"petLive",limit:2});
    assert.equal(p.pending,3);assert.equal(p.next,2);assert.ok(p.more);
    assert.equal(p.items[0].key,stream+"-1");assert.equal(p.items[0].kind,"poke");
    assert.ok(p.items[0].receivedAt>=p.items[0].at);
    let closed=once(s,"close");s.close();await closed;s=await connect();
    assert.deepEqual(s.petCombo,{stream,best:1,achievedAt:items[2].at});
    await send(items.slice(2));
    const rest=await post({op:"petLive",stream,after:p.next});
    assert.deepEqual(rest.items.map(x=>x.kind),["throw","land","rebound","open"]);
    const delivered={op:"petSent",stream,eventIds:[1,3],receipt:"LOCAL-TEST-ONLY"};
    assert.equal((await post({...delivered,eventIds:[6]})).error,"PET_ACTION_REQUIRED");
    assert.equal((await post({...delivered,eventIds:[8]})).error,"PET_ACTION_REQUIRED");
    assert.equal((await post({...delivered,stream:"f".repeat(32)})).error,"PET_STREAM_CHANGED");
    assert.equal((await post(delivered)).marked,2);
    assert.equal((await post(delivered)).duplicate,true);
    await send(items);
    const all=await post({op:"petLive"});
    assert.equal(all.items.length,6);
    assert.deepEqual(all.items.map(e=>!!e.sentAt),[true,false,true,false,false,false]);
    const extra=Array.from({length:61},(_,i)=>({eventId:i+7,kind:"poke",at:Date.now(),ordinal:i+2}));
    await send(extra.slice(0,32));await send(extra.slice(32));
    const batch={op:"petSent",stream,eventIds:extra.map(x=>x.eventId),receipt:"LOCAL-TEST-"+ "x".repeat(300)};
    assert.equal((await post({...batch,receipt:" "})).status,400);
    assert.equal((await post(batch)).marked,61);
    assert.equal((await post(batch)).duplicate,true);
  }finally{const closed=once(s,"close");s.close();await closed;}
});
test("Android OkHttp transport against actual local Worker",{skip:!process.env.TEST_ANDROID,timeout:190000},async()=>{
  const win=process.platform==="win32";
  const args=["-p","../android",":app:testDebugUnitTest","--offline","--rerun","--console","plain"];
  if(process.env.TEST_WIRE_ONLY)args.push("--tests","cn.dafeilong.bridge.WireTest");
  const report=await exec(win?"cmd.exe":"../android/gradlew",win?["/d","/c","..\\android\\gradlew.bat",...args]:args,
    {TEST_RELAY_URL:origin,TEST_RELAY_KEY:key});
  assert.ok(report.includes("BUILD SUCCESSFUL"));
  const xml=readFileSync("../android/app/build/test-results/testDebugUnitTest/TEST-cn.dafeilong.bridge.WireTest.xml","utf8");
  assert.match(xml,/OKHTTP_LOCAL_RECONNECT_MS=\d+/);
  console.log(xml.match(/OKHTTP_LOCAL_RECONNECT_MS=\d+/)[0]);
  for(const field of [/PET_LIVE_READ_MS=\d+/,/PET_LIVE_REPLAY_MS=\d+/,/PET_LOCAL_APPEND_TO_READ_MS=\d+/,/PET_OFFLINE_TO_READ_MS=\d+/,/PET_CHAT_DELIVERY=NOT_TESTED/]){
    assert.match(xml,field);
    console.log(xml.match(field)[0]);
  }
});
