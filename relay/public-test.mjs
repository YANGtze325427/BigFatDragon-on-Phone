// Run from the relay directory. --cloud-lab keeps an interactive test session on that computer.
// The lab accepts device connections from the public network. The controller stays on loopback.
// No persistent Worker or owner credentials are needed.
import {Miniflare,convertV4MiniflareOptions} from "miniflare";
import {createHash,randomBytes} from "node:crypto";
import {existsSync,mkdirSync,readFileSync,writeFileSync,unlinkSync} from "node:fs";
import {createServer,request} from "node:http";
import {spawn} from "node:child_process";
import {once} from "node:events";
import {setTimeout as wait} from "node:timers/promises";
import {probe} from "./probe.mjs";

const lab=process.argv.includes("--cloud-lab");
const binary=process.env.CLOUDFLARED_EXE;
const setupFile="../.private/lab-"+randomBytes(6).toString("hex")+".txt";
mkdirSync("../dist",{recursive:true});
mkdirSync("../.private",{recursive:true,mode:0o700});
if(!binary)throw Error("Set CLOUDFLARED_EXE");
const sha=data=>createHash("sha256").update(data).digest("hex");
const key=randomBytes(32).toString("hex");
const files=new Map();
for(const name of ["bridge.apk","practice.apk","SHA256SUMS","Dafeilong-Dot.zip"]){
  if(existsSync("./public/"+name))files.set("/"+name,readFileSync("./public/"+name));
  else if(existsSync("./public/"+name+".index")){
    const {parts}=JSON.parse(readFileSync("./public/"+name+".index","utf8"));
    files.set("/"+name,Buffer.concat(Array.from({length:parts},(_,i)=>readFileSync("./public/"+name+".part"+i))));
  }
}
const types={"/":"text/html","/style.css":"text/css","/desk.js":"text/javascript","/practice.js":"text/javascript"};
const assets=async req=>{
  const path=new URL(req.url).pathname;
  if(files.has(path))return new Response(files.get(path));
  if(!Object.hasOwn(types,path))return new Response("",{status:404});
  return new Response(readFileSync("./public"+(path==="/" ? "/index.html":path)),{headers:{"content-type":types[path]+"; charset=utf-8"}});
};
const mf=new Miniflare(convertV4MiniflareOptions({host:"127.0.0.1",workers:[{name:"test-bridge",modules:true,scriptPath:"worker.mjs",
  compatibilityDate:"2026-03-01",bindings:{DEVICE_KEY:key},serviceBindings:{ASSETS:assets},durableObjects:{ROOM:{className:"PhoneRoom",useSQLite:true}}}]}));
const local=await mf.ready;
let live=true,probing=true;
const serve=(req,res)=>{
  const data=files.get(req.url);
  if(data&&req.method==="GET"){
    res.writeHead(200,{"cache-control":"no-store","content-type":req.url.endsWith(".apk")?"application/vnd.android.package-archive":req.url.endsWith(".zip")?"application/zip":"text/plain",
      "content-length":data.length,"content-disposition":"attachment"});res.end(data);return;
  }
  const body=probing&&req.method==="POST"&&req.url==="/api/call";
  if(!live||(!body && !(req.method==="GET"&&req.url==="/health"))){res.writeHead(404);res.end();return;}
  const options={method:req.method,headers:{"Content-Type":"application/json",Authorization:req.headers.authorization||""}};
  const upstream=request(new URL(req.url,local),options,resp=>{
    res.writeHead(resp.statusCode,{"content-type":"application/json","cache-control":"no-store"});resp.pipe(res);
  });
  upstream.on("error",()=>res.destroy());
  req.pipe(upstream);
};
const proxy=createServer(serve);
proxy.on("upgrade",(req,sock,head)=>{
  if(!live||req.url!=="/api/device"||req.headers.authorization!=="Bearer "+key){sock.destroy();return;}
  const headers={"Connection":"Upgrade","Upgrade":"websocket"};
  for(const name of ["sec-websocket-key","sec-websocket-version","authorization","x-control"])
    if(req.headers[name])headers[name]=req.headers[name];
  const up=request(new URL("/api/device",local),{headers});
  up.on("upgrade",(resp,peer,buf)=>{
    sock.write("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: "+resp.headers["sec-websocket-accept"]+"\r\n\r\n");
    if(head.length)peer.write(head);if(buf.length)sock.write(buf);
    peer.on("error",()=>sock.destroy());sock.on("error",()=>peer.destroy());
    sock.once("close",()=>peer.destroy());peer.once("close",()=>sock.destroy());
    peer.pipe(sock);sock.pipe(peer);
  });
  up.on("error",()=>sock.destroy());up.on("response",()=>sock.destroy());up.end();
});
proxy.listen(0,"127.0.0.1");await once(proxy,"listening");
const proc=spawn(binary,["tunnel","--no-autoupdate","--protocol","http2","--url","http://127.0.0.1:"+proxy.address().port],
  {windowsHide:true,stdio:["ignore","ignore","pipe"]});
const wipe=()=>{if(existsSync(setupFile))unlinkSync(setupFile)};
const shutdown=()=>{
  live=false;
  try{wipe()}finally{proc.kill();proxy.close();proxy.closeAllConnections();}
};
process.once("exit",wipe);
process.on("SIGINT",shutdown);process.on("SIGTERM",shutdown);process.on("SIGHUP",shutdown);
try{
  const url=await new Promise((resolve,reject)=>{
    let buffered="";
    const timer=setTimeout(()=>reject(Error("No Quick Tunnel URL")),60000);
    proc.once("exit",()=>{clearTimeout(timer);reject(Error("Tunnel exited"))});
    proc.once("error",e=>{clearTimeout(timer);reject(e)});
    proc.stderr.on("data",b=>{
      buffered=(buffered+b).slice(-5000);
      const addr=buffered.match(/https:\/\/[a-z0-9-]+\.trycloudflare\.com/);
      if(addr){clearTimeout(timer);resolve(addr[0])}
      if(/ERR|Registered tunnel connection/.test(String(b)))console.log(String(b).slice(0,280));
    });
  });
  console.log("TEMP_TEST_ORIGIN",url);
  let ok=false;
  for(let i=0;i<18&&!ok;i++){
    if(!live||proc.exitCode!==null)throw Error("Tunnel closed");
    await wait(2400);
    try{
      const h=await fetch(url+"/health",{signal:AbortSignal.timeout(8000)});
      ok=h.ok&&(await h.json()).ready===true;
      if(!ok)console.log("health",h.status);
    }catch(e){console.log(e.cause?.code||e.name)}
  }
  if(!ok)throw Error("No public health response. Check DNS, then restart to obtain a new temporary URL.");
  const downloads={};
  for(const [path,bytes] of files){
    let r;
    for(let attempt=1;attempt<=3;attempt++){
      try{
        r=await fetch(url+path,{signal:AbortSignal.timeout(100000),redirect:"error"});
        if(!r.ok)throw Error("HTTP "+r.status);
        downloads[path]=sha(Buffer.from(await r.arrayBuffer()));
        break;
      }catch(e){if(attempt===3)throw e;await wait(2000); }
    }
    if(downloads[path]!==sha(bytes))throw Error("Download mismatch: "+path+" "+r.status);
  }
  console.log("DOWNLOADS_VERIFIED",Object.keys(downloads));
  const data=await probe(url,key);
  const report={protocol:"HTTPS/WSS",originHost:process.platform+" loopback workerd through temporary Cloudflare Quick Tunnel",...data,downloads};
  writeFileSync("../dist/temporary-test.json",JSON.stringify(report,null,2));
  console.log(report);
  probing=false;
  if(lab){
    const ui=await fetch(local.origin);
    if(!ui.ok||!(await ui.text()).includes("手机大肥龙"))throw Error("Local controller failed");
    const blocked=await fetch(url+"/api/call",{method:"POST",headers:{"Content-Type":"application/json"},body:'{"op":"status"}',signal:AbortSignal.timeout(13000)});
    if(blocked.status!==404)throw Error("Unexpected public control route");
    const localProbe=await probe(url,key,local.origin);
    writeFileSync("../dist/lab-test.json",JSON.stringify({...localProbe,controller:"loopback",publicCommands:blocked.status},null,2));
    console.log("LOCAL_CONTROLLER_PUBLIC_WSS",localProbe.roundTripMs);
    if(live&&!process.argv.includes("--check-only")){
      writeFileSync(setupFile,["本次临时测试 · 只在手机桥中填写，勿分享",url,key,"控制台 "+local.origin].join("\n"),{mode:0o600,flag:"wx"});
      console.log("LAB_READY",local.origin,"phone settings file",setupFile);
      await once(proc,"exit");
    }
  }else{
    live=false;
    const minutes=Math.min(90,Math.max(0,Number(process.env.KEEP_DOWNLOAD_MINUTES||"0")));
    if(minutes>0){
      console.log("Downloads only for "+minutes+" minutes");
      await Promise.race([wait(minutes*60000,undefined,{ref:false}),once(proc,"exit")]);
    }
  }
}finally{
  shutdown();await mf.dispose();
}
