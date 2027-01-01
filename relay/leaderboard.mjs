import {DurableObject} from "cloudflare:workers";

const json=(body,status=200)=>Response.json(body,{status,headers:{"cache-control":"no-store"}});
const encoder=new TextEncoder();
const digest=async s=>Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",encoder.encode(s))),x=>x.toString(16).padStart(2,"0")).join("");
const page=`<!doctype html><html lang="zh"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>大肥龙全球连摔榜</title><style>body{font:16px system-ui;color:#493567;background:#faf6ff;margin:24px auto;max-width:580px;padding:0 16px}h1{font-size:28px}p{color:#786299}table{border-collapse:collapse;width:100%;background:white;border-radius:16px;overflow:hidden}th,td{text-align:left;padding:14px 9px;border-bottom:1px solid #e9dff7}td:nth-child(3){font-weight:bold;color:#7853b2}small{color:#786299}</style><h1>🐉 全球连摔榜</h1><p>连续抛飞、不落地的最高 Combo。</p><table><thead><tr><th>名次</th><th>玩家</th><th>Combo</th><th>达成</th></tr></thead><tbody id="rows"></tbody></table><p id="status">加载中…</p><script>fetch('/api/scores').then(r=>r.json()).then(d=>{const table=document.querySelector('#rows');d.entries.forEach((e,i)=>{const row=table.insertRow();[i+1,e.name,e.combo,new Date(e.achievedAt).toLocaleString()].forEach(v=>row.insertCell().textContent=v)});document.querySelector('#status').textContent=d.entries.length?'共 '+d.entries.length+' 位玩家':'等第一位大肥龙摔手！'}).catch(()=>document.querySelector('#status').textContent='加载失败，请刷新。')</script></html>`;
export default {async fetch(request,env){
  const path=new URL(request.url).pathname;
  if(path==="/"&&request.method==="GET")return new Response(page,{headers:{"content-type":"text/html;charset=utf-8","cache-control":"no-store"}});
  if(path!=="/api/scores")return json({ok:false},404);
  return env.BOARD.getByName("global").fetch(request);
}};
export class ComboBoard extends DurableObject{
  constructor(ctx,env){
    super(ctx,env);
    this.sql=ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS scores (key TEXT PRIMARY KEY, name TEXT NOT NULL, combo INTEGER NOT NULL, achievedAt INTEGER NOT NULL)");
  }
  entries(){
    return this.sql.exec("SELECT name,combo,achievedAt FROM scores ORDER BY combo DESC, achievedAt ASC, key ASC").toArray();
  }
  async fetch(request){
    if(request.method==="GET")return json({ok:true,entries:this.entries()});
    const key=request.headers.get("authorization")?.match(/^Bearer ([0-9a-f]{64})$/)?.[1];
    if(request.method==="DELETE"){
      if(!key)return json({ok:false,error:"invalid_key"},400);
      this.sql.exec("DELETE FROM scores WHERE key=?",await digest(key));
      return json({ok:true,entries:this.entries()});
    }
    if(request.method!=="POST")return json({ok:false},405);
    let q;try{q=await request.json()}catch{return json({ok:false,error:"invalid_json"},400)}
    const name=typeof q?.name==="string"?q.name.trim():"";
    if(!key||!name||Array.from(name).length>40||!Number.isSafeInteger(q.combo)||q.combo<1||!Number.isSafeInteger(q.achievedAt)||q.achievedAt<1)
      return json({ok:false,error:"invalid_score"},400);
    this.sql.exec("INSERT INTO scores VALUES(?,?,?,?) ON CONFLICT(key) DO UPDATE SET name=excluded.name,combo=MAX(scores.combo,excluded.combo),achievedAt=CASE WHEN excluded.combo>scores.combo THEN excluded.achievedAt ELSE scores.achievedAt END",await digest(key),name,q.combo,q.achievedAt);
    return json({ok:true,entries:this.entries()});
  }
}
