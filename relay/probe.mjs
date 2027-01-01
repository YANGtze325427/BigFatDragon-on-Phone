// Initial deployment check only. No real phone, screenshot, gestures, or saved secrets.
import WebSocket from "ws";
import {createHash,randomBytes} from "node:crypto";
import {once} from "node:events";
import assert from "node:assert/strict";
import {setTimeout as wait} from "node:timers/promises";
import {pathToFileURL} from "node:url";
const rand=n=>randomBytes(n).toString("hex");
const sha=s=>createHash("sha256").update(s).digest("hex");
const tick=()=>Math.round(performance.now());

export async function probe(url,key,controller=url){
  const u=new URL(url);
  if((u.protocol!=="https:"&&u.hostname!=="127.0.0.1")||u.origin!==url||!key.match(/^[a-f0-9]{64}$/))
    throw Error("Expected HTTPS origin and device key");
  if(controller!==url && !/^http:\/\/127\.0\.0\.1:\d+$/.test(controller))throw Error("Only loopback override allowed");
  const token=rand(32);
  async function post(value){
    const r=await fetch(controller+"/api/call",{method:"POST",body:JSON.stringify(value),
      redirect:"error",signal:AbortSignal.timeout(18000),headers:{"Content-Type":"application/json",Authorization:"Bearer "+token}});
    return r.json();
  }
  if((await post({op:"status"})).error!=="OFFLINE")throw Error("Room in use or unavailable. Probe cancelled.");
  const stamp=new Date().toISOString(),start=tick();
  const ws=new WebSocket(url.replace(/^http/,"ws")+"/api/device",{handshakeTimeout:12000,
    headers:{Authorization:"Bearer "+key,"X-Control":sha(token)}});
  try{
    const [hello]=await once(ws,"message",{signal:AbortSignal.timeout(15000)});
    assert.equal(JSON.parse(hello).op,"hello");
    const openMs=tick()-start;
    ws.on("message",raw=>{
      const q=JSON.parse(raw);
      if(q.op==="status")ws.send(JSON.stringify({id:q.id,ok:true,simulated:true}));
    });
    const roundTripMs=[];
    for(let i=0;i<3;i++){
      const t=tick();
      if(!(await post({op:"status"})).simulated)throw Error("Unexpected device response");
      roundTripMs.push(tick()-t);
    }
    ws.close();
    for(let i=0;i<10;i++){
      await wait(150);
      if((await post({op:"status"})).error==="OFFLINE")
        return {stamp,url,simulated:true,openMs,roundTripMs,removed:true};
    }
    throw Error("Offline check failed");
  }finally{ws.terminate();}
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){
  let key="";
  process.stdin.setEncoding("utf8");
  for await(const part of process.stdin)key+=part;
  console.log(JSON.stringify(await probe(process.argv[2],key.trim())));
}
