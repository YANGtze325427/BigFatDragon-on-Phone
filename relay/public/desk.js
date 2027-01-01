import {practice} from "./practice.js";
let device=new URLSearchParams(location.search).get("device")||"personal";
let session=device==="personal"?"session":"session:"+device;
const $=id=>document.getElementById(id);
let testing=false,shownApp=null;
let resumeView=false;
let token=localStorage.getItem(session)||sessionStorage.getItem(session),frame=null,busy=false,down,previousConnection=null;
const history=[];
let boardProof=null;
const messages={
  STATUS_TIMEOUT:"手机状态查询超时",ALL_FILES_PERMISSION_REQUIRED:"请在手机上开启文件访问",SCREEN_PAUSED:"屏幕暂不可用，亮屏后可继续",EMPTY_SCOPE:"手机上暂无已选应用",BAD_COMMAND:"请检查指令参数",
  STOPPED:"手机已停止共享",ACCESSIBILITY_RECONNECTING:"无障碍服务重连中",
  STALE_FRAME:"窗口已变化，可重新读取控件",OUTSIDE_SCOPE:"当前窗口不在所选应用中",OFFLINE:"手机离线，等待重连",
  UNAUTHORIZED:"请核对绑定的控制凭据",RESULT_UNKNOWN:"未收到回执，请读屏核对结果",
  NO_ACCESSIBLE_WINDOW:"暂无可读窗口",NO_VISIBLE_APP:"未找到可见窗口",MULTIPLE_APPS:"有其他应用覆盖了所选窗口",
  SHARE_NOT_VISIBLE:"暂时看不到共享内容",FRAME_TIMEOUT:"取图超时",FRAME_MISSING:"本次未取得画面",
  OUTSIDE_APP:"该位置在所选应用以外",WINDOW_CHANGED:"窗口正在切换",APP_NOT_FOUND:"未找到启动入口",
  LAUNCH_UNCONFIRMED:"尚未看到目标应用",FOCUS_EDITABLE_FIRST:"请先点按输入框",SHARE_FULL_DISPLAY:"共享画面尺寸与显示器不一致",
  OVERLAY:"该位置被遮挡",SYSTEM_OVERLAY:"系统面板覆盖了所选窗口",PASSWORD_REPLACE_ONLY:"密码框请用替换方式输入",
  DISPLAY_UNAVAILABLE:"当前显示器不可用",PROJECTION_SCOPE:"当前共享模式仅对应所选内容",CLIPBOARD_FOCUS_UNAVAILABLE:"剪贴板窗口未取得焦点",
  INVALID_PATH:"请填写有效的相对路径",OCR_UNAVAILABLE:"未能识别画面",DEPLOYMENT_NOT_READY:"此设备尚未登记",
  DEVICE_FileNotFoundException:"找不到指定文件或目录",DEVICE_SecurityException:"系统未授权此操作",DEVICE_IOException:"读写文件失败"};
const feedback={private_text_accepted:"已发送私密文字",clipboard_read:"已读取剪贴板",clipboard_written:"剪贴板已核对",
  files_list:"已列出目录",files_read:"已读取文件",files_write:"已写入文件",files_delete:"已删除",files_mkdir:"目录已就绪",
  home_accepted:"已发送桌面指令",recents_accepted:"已请求最近任务",notifications_accepted:"已请求通知栏",quickSettings_accepted:"已请求快捷设置",read:"已读取",gesture_completed:"手势完成",text_observed:"已读到输入内容",text_unconfirmed:"未确认输入结果",
  launch_observed:"已启动",back_accepted:"已发送返回",gesture_unknown:"手势结果未知",cancelled:"手势取消",rejected:"手机未执行",
  text_accepted:"已发送文字",launch_pending:"系统启动尚无回执",launch_requested:"已请求启动"};
function controls(){
  document.querySelectorAll("button").forEach(b=>b.disabled=busy||testing);
  $("launch").disabled=busy||testing||!$("apps").value;
}
function clear(){
  $("lines").textContent="";shownApp=null;down=null;$("more").hidden=true;$("empty").textContent="等待读取画面";
  frame=null;$("image").hidden=true;$("image").removeAttribute("src");$("tree").textContent="";
  $("empty").hidden=false;$("caption").textContent="";
}
function reset(){
  clear();sessionStorage.removeItem(session);
  if(localStorage.getItem(session)===token)localStorage.removeItem(session);
  token=null;previousConnection=null;resumeView=false;history.length=0;boardProof=null;$("proof").textContent="";
  $("work").hidden=true;$("gate").hidden=false;$("live").textContent="等待载入凭据";$("text").value="";
  $("data").value="";$("entries").textContent="";$("apps").replaceChildren();$("result").textContent="";
}
function render(r){
  if(r.model){
    $("device").textContent=r.model;
    if(r.displays){
      const el=$("display"),selected=el.value;
      el.replaceChildren(...r.displays.map(d=>new Option(d.name+" · "+d.width+" × "+d.height,d.id)));
      if(r.displays.some(d=>String(d.id)===selected))el.value=selected;
    }
    $("network").textContent=[r.cellular?"移动数据":"",r.wifi?"Wi-Fi":"",r.vpn?"中继使用 VPN":"",
      "第 "+r.connections+" 次连接",r.recoveryMs>=0?"重连 "+r.recoveryMs+" ms":"",r.screenPaused?"解锁后继续":r.accessibilityReady===false?"无障碍重连中":""].filter(Boolean).join(" · ");
    if(r.screenPaused||r.accessibilityReady===false||(previousConnection!==null&&previousConnection!==r.connections)){resumeView=Boolean(frame)||resumeView;clear();}
    previousConnection=r.connections;
    $("practice").hidden=!r.allowed.includes("cn.dafeilong.practice");
    const pick=$("apps");
    if(!r.allApps&&shownApp&&!r.allowed.includes(shownApp))clear();
    if(JSON.stringify([...pick.options].map(o=>o.value))!==JSON.stringify(r.allowed)){
      const selected=pick.value;
      pick.replaceChildren(...r.allowed.map(p=>new Option(p,p)));
      if(r.allowed.includes(selected))pick.value=selected;
    }
    if(!frame)$("empty").textContent=pick.value?"等待读取画面":"手机上未选择应用";
  }
  if(r.feedback==="clipboard_read"||r.feedback==="files_read")$("data").value=r.text;
  if(r.entries)$("entries").textContent=r.entries.map(e=>e.name+(e.directory?"/":" · "+e.bytes+" B")).join("\n")||"空目录";
  if(!r.frame)return;
  const append=r.frame===frame&&r.nodeOffset>0;
  if(!append)clear();
  frame=r.frame;shownApp=r.pkg;
  $("more").hidden=!r.truncated;
  const lines=(r.nodes||[]).map(n=>[n.bounds.join(","),n.editable?"输入框":n.clickable?"可点按":n.scrollable?"可滑动":"",
    n.focused?"焦点":"",n.checked===true?"已开启":n.checked===false?"已关闭":"",n.enabled===false?"不可用":"",n.text,n.textTruncated?"…":"",n.id].filter(Boolean).join("  ")).join("\n");
  $("tree").textContent=[append?$("tree").textContent:"",lines].filter(Boolean).join("\n")||"没有可读控件";
  if(append){
    if(!r.truncated)$("result").textContent=$("result").textContent.replace("控件分批返回","控件已读完");
    return;
  }
  $("caption").textContent=r.pkg+" · "+r.width+" × "+r.height+" · "+r.rotation+"°";
  if(r.ocr)$("lines").textContent=r.ocr.map(line=>line.bounds.join(",")+"  "+line.text).join("\n")||"没有识别到文字";
  if(r.jpeg||r.png){
    $("image").src=r.png?"data:image/png;base64,"+r.png:"data:image/jpeg;base64,"+r.jpeg;$("image").hidden=false;$("empty").hidden=true;
  }else $("empty").textContent="已读取界面信息";
}
async function call(q,quiet=false){
  if(busy)return;
  const write=["tap","swipe","text","nodes"].includes(q.op)||(q.op==="back"&&frame);
  if(write&&frame)q.frame=frame;
  if(!["status","disconnect","files","clipboard"].includes(q.op)){
    q.display=Number($("display").value);
    if(!testing){q.format=$("format").value;q.quality=Number($("quality").value);}
  }
  const start=performance.now();
  busy=true;controls();
  if(!quiet)$("live").textContent="等待手机…";
  let reloaded=false,reply;
  try{
    const response=await fetch("/api/call",{method:"POST",redirect:"error",
      headers:{"Content-Type":"application/json","X-Device":device,...(token?{Authorization:"Bearer "+token}:{})},
      body:JSON.stringify(q)});
    const r=await response.json();
    const ms=Math.round(performance.now()-start);reply=r;r.roundTripMs=ms;
    history.push({dispatched:r.dispatched,systemFeedback:r.systemFeedback,observation:r.observation,
      observationError:r.observationError,outcome:r.outcome,imageError:r.imageError,truncated:r.truncated,stage:r.stage,time:new Date().toISOString(),op:q.op,ok:r.ok,error:r.error,feedback:r.feedback,
      ms,deviceMs:r.deviceMs,model:r.model,api:r.api,cellular:r.cellular,wifi:r.wifi,vpn:r.vpn,connections:r.connections,recoveryMs:r.recoveryMs,
      width:r.width,height:r.height,rotation:r.rotation,frame:r.frame,id:r.id});

    if(q.op==="disconnect"&&r.ok){reset();return;}
    if(!r.ok&&!r.frame){
      if(["OFFLINE","RESULT_UNKNOWN","SCREEN_PAUSED","ACCESSIBILITY_RECONNECTING","TRANSPORT_CHANGED"].includes(r.error))
        resumeView=!!frame||resumeView||["screen","state","ocr"].includes(q.op);
      if(q.op!=="nodes")clear();
      if(response.status===401){
        const fresh=localStorage.getItem(session);
        if(fresh&&fresh!==token){token=fresh;reloaded=true;}else reset();
      }
      else if(r.model)render(r);
      throw Error([feedback[r.feedback],messages[r.error]||r.error].filter(Boolean).join(" · "));
    }
    $("gate").hidden=true;$("work").hidden=false;$("live").textContent="已连接";
    if(r.observationError&&!r.frame)clear();
    render(r);
    if(!quiet)$("result").textContent=[r.dispatched?"已派发":"",feedback[r.feedback]||r.feedback||messages[r.error]||"已连接",
      r.observation==="screen"?"画面已回读":r.observation==="nodes"?"控件已回读":"",r.outcome==="unknown"&&r.dispatched?"效果待核对":"",
      r.error&&r.feedback?(messages[r.error]||r.error):"",r.ocrError||"",r.nodeError?(messages[r.nodeError]||r.nodeError):"",r.observationError?(messages[r.observationError]||r.observationError):"",
      r.imageError?(messages[r.imageError]||r.imageError):"",r.truncated?"控件分批返回":"",r.masked?"密码框已遮挡":"",ms+" ms"].filter(Boolean).join(" · ");
  }catch(e){
    if(!reply)resumeView=!!frame||resumeView;
    if(q.op!=="nodes")clear();$("live").textContent=token?"等待读回":"等待载入凭据";
    $(token?"result":"warn").textContent=(e.name==="Error"?e.message:"连接异常，请重新读屏");
  }finally{
    busy=false;controls();
  }
  if(reloaded)await call({op:"status"});
  if(reply?.frame&&frame)resumeView=false;
  if(q.op==="status"&&reply?.ok&&resumeView&&!reply.screenPaused&&reply.accessibilityReady!==false&&!testing){
    resumeView=false;await call({op:"screen"});
  }
  if(reply?.truncated&&reply.frame&&!testing&&reply.frame===frame){
    const cursor=reply.frame;
    // A newer action supersedes this optional read. Never block input on a full scan.
    setTimeout(()=>{if(!busy&&!testing&&cursor===frame&&!$("more").hidden)call({op:"nodes"},true)},0);
  }
  return reply;
}
$("input").onsubmit=e=>{e.preventDefault();const text=$("text").value;$("text").value="";call({op:"text",text,mode:$("mode").value})};
$("launch").onclick=()=>call({op:"launch",pkg:$("apps").value});
for(const op of ["screen","state","back","home","recents","notifications","quickSettings","ocr"])$(op).onclick=()=>call({op});
$("more").onclick=()=>call({op:"nodes"});
$("end").onclick=()=>call({op:"disconnect"});
$("display").onchange=()=>{clear();call({op:"screen"});};
$("readClip").onclick=()=>call({op:"clipboard"});
$("writeClip").onclick=()=>call({op:"clipboard",text:$("data").value});
for(const button of document.querySelectorAll("[data-action]"))button.onclick=()=>{
  const action=button.dataset.action;
  call({op:"files",action,path:$("path").value,...(action==="write"?{text:$("data").value}:{})});
};
$("gesture").onclick=()=>{
  try{call({op:"gesture",strokes:JSON.parse($("strokes").value)})}
  catch{$("result").textContent="请填写 JSON 路径数组";}
};
for(const op of ["tap","hold","swipe"])$(op).onclick=()=>{
  const q={op};
  if($("duration").value)q.ms=Number($("duration").value);
  for(const k of op!=="swipe"?["x","y"]:["x","y","x2","y2"]){
    if(!$(k).value){$("result").textContent="请填入所有起止坐标";return;}
    q[k]=Number($(k).value);
  }
  call(q);
};
function pos(e){
  const el=$("image"),r=el.getBoundingClientRect();
  return [Math.floor((e.clientX-r.left)*el.naturalWidth/r.width),Math.floor((e.clientY-r.top)*el.naturalHeight/r.height)];
}
$("image").onpointerdown=e=>{
  if(!busy&&!testing&&e.isPrimary&&e.button===0){down=[...pos(e),performance.now(),frame];e.target.setPointerCapture(e.pointerId);}
};
$("image").onpointercancel=()=>down=null;
$("image").onpointerup=e=>{
  if(!down||busy||!e.isPrimary)return;
  const [x,y,start,id]=down,[x2,y2]=pos(e);down=null;
  if(id!==frame||x2<0||y2<0||x2>=e.target.naturalWidth||y2>=e.target.naturalHeight)return;
  const ms=Math.max(1,Math.round(performance.now()-start));
  call(Math.hypot(x-x2,y-y2)<10?(ms>=500?{op:"hold",x,y,ms}:{op:"tap",x,y}):{op:"swipe",x,y,x2,y2,ms});
};
$("import").onchange=async()=>{
  const file=$("import").files[0];
  if(!file)return;
  try{
    const saved=JSON.parse(await file.text());
    if(saved.origin!==location.origin||!/^[0-9a-f]{64}$/.test(saved.token)||!/^[A-Za-z0-9_-]+$/.test(saved.device||"personal"))
      throw Error();
    device=saved.device||"personal";session=device==="personal"?"session":"session:"+device;
    const u=new URL(location.href);
    if(device==="personal")u.searchParams.delete("device");else u.searchParams.set("device",device);
    window.history.replaceState(null,"",u);
    token=saved.token;localStorage.setItem(session,token);$("warn").textContent="";
    await call({op:"status"});
  }catch{$("warn").textContent="请使用此中继的有效会话文件";}
  finally{$("import").value="";}
};
$("export").onclick=()=>{
  if(!token)return;
  const a=document.createElement("a");
  const saved={origin:location.origin,token,device};
  a.href=URL.createObjectURL(new Blob([JSON.stringify(saved)],{type:"application/json"}));
  a.download="dafeilong-"+device+".session";a.click();setTimeout(()=>URL.revokeObjectURL(a.href),2000);
};
$("save").onclick=()=>{
  const a=document.createElement("a");
  a.href=URL.createObjectURL(new Blob([JSON.stringify({origin:location.origin,userAgent:navigator.userAgent,history,boardProof},null,2)],{type:"application/json"}));
  a.download="bridge-evidence.json";a.click();setTimeout(()=>URL.revokeObjectURL(a.href),2000);
};
if(token){
  localStorage.setItem(session,token);sessionStorage.removeItem(session);
  call({op:"status"});
}
else fetch("/health").then(r=>r.json()).then(r=>$("live").textContent=r.ready?"中继就绪":"待配置设备密钥").catch(()=>$("live").textContent="中继不可达");
window.addEventListener("storage",e=>{
  if(e.key!==session||busy)return;
  if(!e.newValue)reset();else{token=e.newValue;clear();call({op:"status"});}
});
window.addEventListener("online",()=>{if(token&&!busy&&!testing)call({op:"status"});});
setInterval(()=>{if(token&&!busy&&!testing&&!document.hidden)call({op:"status"},true)},15000);
$("practice").onclick=async()=>{
  if(busy||testing)return;
  testing=true;
  const note=msg=>$("proof").textContent=msg;
  try{
    boardProof=null;
    const report=await practice(call,note);
    if($("keep").checked)boardProof=report.proof;
    note("已读回「验收完成 "+report.phrase+"」 · "+report.ms.length+" 次请求 · "+(report.mobile?"移动数据":"请核实网络"));
    history.push({op:"practice",ok:true,verified:$("keep").checked?report.phrase:true,ms:report.ms,at:new Date().toISOString()});
  }catch(e){note(e.message);}
  finally{testing=false;controls();}
};
