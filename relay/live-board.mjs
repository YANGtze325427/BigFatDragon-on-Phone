// End-to-end exercise of this project's deployed web client and the real
// standalone board. The paired browser remains authorized after playback.
import assert from "node:assert/strict";
import {readFileSync,writeFileSync,mkdirSync} from "node:fs";
import {chromium} from "playwright-core";

const [sessionFile,folder]=process.argv.slice(2);
if(!sessionFile||!folder)throw Error("Usage: node live-board.mjs PRIVATE_SESSION OUTPUT_DIRECTORY");
const saved=JSON.parse(readFileSync(sessionFile,"utf8"));
const site=new URL(saved.origin);
assert.equal(site.protocol,"https:");
const device=saved.device||"personal";
if(device!=="personal")site.searchParams.set("device",device);
const browser=await chromium.launch({executablePath:process.env.TEST_CHROME,headless:true});
try{
  const page=await browser.newPage({viewport:{width:1140,height:900}});
  const errors=[];
  page.on("pageerror",e=>errors.push(e.name));
  const navigation=await page.goto(site.href);
  assert.equal(new URL(navigation.url()).origin,site.origin);
  if(await page.locator("#import").count()){
    await page.setInputFiles("#import",sessionFile);
  }else{
    // The 0.1.9 controller predates the session file picker.
    await page.evaluate(token=>localStorage.setItem("session",token),saved.token);
    await page.reload();
  }
  await page.waitForSelector("#work");
  await page.getByText("验收记录",{exact:true}).click();
  await page.check("#keep");
  await page.click("#practice");
  await page.waitForFunction(()=>{
    const proof=document.querySelector("#proof").textContent;
    return proof!==""&&!proof.startsWith("验收中");
  },{},{timeout:180000});
  const proof=await page.innerText("#proof");
  const outcome=await page.innerText("#result");
  const exportFile=page.waitForEvent("download");
  await page.click("#save");
  const raw=readFileSync(await (await exportFile).path(),"utf8");
  assert.ok(!raw.includes(saved.token));
  const result=JSON.parse(raw);
  assert.ok(!result.history.some(a=>a.op==="disconnect"||a.op==="pair"));
  const steps=result.history.map(a=>[a.op,a.feedback||a.error,a.ms]);
  console.log(JSON.stringify({proof,outcome,steps,errors}));
  assert.match(proof,/已读回「验收完成 飞龙[0-9]+」/);
  const {jpeg,...meta}=result.boardProof;
  assert.ok(jpeg?.length>1024);
  mkdirSync(folder,{recursive:true});
  writeFileSync(folder+"/browser.json",JSON.stringify({...result,boardProof:meta,proof,outcome,errors},null,2));
  writeFileSync(folder+"/browser.jpg",Buffer.from(jpeg,"base64"));
  assert.deepEqual(errors,[]);
}finally{await browser.close();}
