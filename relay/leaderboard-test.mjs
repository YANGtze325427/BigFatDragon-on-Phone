import {Miniflare,convertV4MiniflareOptions} from "miniflare";
import assert from "node:assert/strict";
import {test} from "node:test";
test("public ranking stores personal best and sorts independent players",async()=>{
  const mf=new Miniflare(convertV4MiniflareOptions({host:"127.0.0.1",workers:[{name:"leaderboard",modules:true,scriptPath:"leaderboard.mjs",compatibilityDate:"2026-03-01",durableObjects:{BOARD:{className:"ComboBoard",useSQLite:true}}}]}));
  try{
    const post=async(key,name,combo,achievedAt)=>mf.dispatchFetch("http://rank.test/api/scores",{method:"POST",headers:{authorization:"Bearer "+key,"content-type":"application/json"},body:JSON.stringify({name,combo,achievedAt})});
    assert.equal((await mf.dispatchFetch("http://rank.test/api/scores")).status,200);
    assert.equal((await post("a".repeat(64),"A",23,100)).status,200);
    await post("b".repeat(64),"B",51,200);
    await post("b".repeat(64),"B",22,300);
    await post("c".repeat(64),"C",51,250);
    const r=await (await mf.dispatchFetch("http://rank.test/api/scores")).json();
    assert.deepEqual(r.entries,[{name:"B",combo:51,achievedAt:200},{name:"C",combo:51,achievedAt:250},{name:"A",combo:23,achievedAt:100}]);
    assert.equal((await post("bad","X",999,120)).status,400);
    const deleted=await (await mf.dispatchFetch("http://rank.test/api/scores",{method:"DELETE",headers:{authorization:"Bearer "+"b".repeat(64)}})).json();
    assert.deepEqual(deleted.entries.map(e=>e.name),["C","A"]);
    assert.match(await (await mf.dispatchFetch("http://rank.test/")).text(),/Combo/);
  }finally{await mf.dispose()}
});
