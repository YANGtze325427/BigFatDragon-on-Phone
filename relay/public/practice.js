// Operates only the optional standalone board, using coordinates from current phone UI nodes.
export async function practice(send,note){
  const pkg="cn.dafeilong.practice";
  const phrase="飞龙"+String(Date.now()).slice(-5);
  let current;
  const timed=[];
  async function step(op,args={}){
    const q={op,...args};
    if(!["screen","launch"].includes(op))q.frame=current.frame;
    let r=await send(q);
    if(r)timed.push(r.roundTripMs);
    // A completed gesture can overlap the IME animation. Never replay it.
    if(r?.dispatched&&r.observationError||r?.error==="WINDOW_CHANGED"&&r.feedback==="gesture_completed"){
      await new Promise(resolve=>setTimeout(resolve,280));
      r=await send({op:"screen"});
      if(r)timed.push(r.roundTripMs);
    }
    if(!r?.ok||r.pkg!==pkg||!r.jpeg||!r.frame)
      throw Error("未取得验收板回读，请重新读屏");
    current=r;
    note("验收中 · "+r.roundTripMs+" ms");
  }
  async function tap(filter){
    const node=current.nodes.find(filter);
    if(!node)throw Error("未找到目标控件");
    const [l,t,r,b]=node.bounds;
    await step("tap",{x:Math.floor((l+r)/2),y:Math.floor((t+b)/2)});
  }
  await step("launch",{pkg});
  // Older phone builds can return a partially animated launch window.
  if(!current.stableCapture){
    await new Promise(resolve=>setTimeout(resolve,350));
    await step("screen");
  }
  await tap(n=>n.editable);
  if(!current.nodes.some(n=>n.editable&&n.focused))throw Error("输入框未取得焦点");
  await step("text",{text:phrase});
  if(!current.nodes.some(n=>n.editable&&n.text===phrase))throw Error("未读到输入文字");
  await tap(n=>n.text==="确认文字");
  if(!current.nodes.some(n=>n.text==="已确认 "+phrase))throw Error("未读到确认结果");
  if(!current.stableCapture){
    await new Promise(resolve=>setTimeout(resolve,450));
    await step("screen");
  }
  for(let i=0;i<7;i++){
    const x=Math.floor(current.width*.5);
    await step("swipe",{x,y:Math.floor(current.height*.78),x2:x,y2:Math.floor(current.height*.25),ms:440});
    // A gesture callback can arrive before inertial scrolling has settled.
    await new Promise(r=>setTimeout(r,500));
    await step("screen");
    if(current.nodes.some(n=>n.text==="验收完成 "+phrase&&n.bounds[1]<current.height&&n.bounds[3]>0)){
      return {proof:{id:current.id,frame:current.frame,jpeg:current.jpeg,capturedAt:current.capturedAt},phrase,ms:timed,mobile:current.cellular&&!current.wifi,connections:current.connections};
    }
  }
  throw Error("未读到末行，未通过");
}
