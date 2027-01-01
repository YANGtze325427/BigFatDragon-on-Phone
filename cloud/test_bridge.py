import base64
import hashlib
import json
import os
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from bridge import Phone, default_session, pet_reply, tool_spec, live_groups, opening_reply
from accept import Trial, BOARD


class AttentionTest(unittest.TestCase):
    def test_pulse_is_one_explicit_authenticated_command(self):
        phone=Phone("https://relay.test","a"*64)
        with patch.object(phone,"send",return_value={"ok":True,"feedback":"vibration_requested"}) as send:
            self.assertTrue(phone.call("attention",text="Tap Update")["ok"])
            send.assert_called_once_with("/api/call",{"op":"attention","text":"Tap Update"})
        self.assertFalse(tool_spec("attention")["annotations"]["readOnlyHint"])

class BubbleTest(unittest.TestCase):
    def test_explicit_bubble_message(self):
        phone=Phone("https://relay.test","a"*64)
        with patch.object(phone,"send",return_value={"ok":True,"bubbleAdded":True}) as send:
            self.assertTrue(phone.call("bubble",text="Hello",messageId="one")["bubbleAdded"])
            send.assert_called_once_with("/api/call",{"op":"bubble","text":"Hello","messageId":"one"})
        self.assertIn("text",tool_spec("bubble")["inputSchema"]["required"])
        self.assertFalse(tool_spec("bubble")["annotations"]["readOnlyHint"])

class TapSequenceTest(unittest.TestCase):
    def test_new_tool_transmits_ordered_duplicate_points_and_duration(self):
        phone=Phone("https://relay.test","a"*64)
        points=[[7,9],[8,20],[7,9]]
        with patch.object(phone,"send",return_value={"ok":True,"sequenceCompleted":3}) as send:
            self.assertEqual(3,phone.call("taps",points=points,ms=70)["sequenceCompleted"])
            send.assert_called_once_with("/api/call",{"op":"taps","points":points,"ms":70})
        spec=tool_spec("taps")
        self.assertEqual(["points"],spec["inputSchema"]["required"])
        self.assertEqual(2,spec["inputSchema"]["properties"]["points"]["items"]["minItems"])
        self.assertFalse(spec["annotations"]["readOnlyHint"])

class PetReportsTest(unittest.TestCase):
    def test_only_this_interval(self):
        counts=dict(poke=2,lift=1,land=4,rebound=5)
        counts["throw"]=3
        s=pet_reply(counts)
        for text in ["戳了2下","拎起来1次","抛出去3次","地上4次","弹起来5次"]:
            self.assertIn(text,s)
        empty=dict.fromkeys(counts,0)
        self.assertNotRegex(pet_reply(empty),"戳|拎|摔|抛|弹")
        self.assertNotRegex(pet_reply({**empty,"poke":12}),"拎|摔|抛|弹")
        for bad in [{},None,{**empty,"poke":True},{**empty,"land":-1}]:
            with self.assertRaises(ValueError):
                pet_reply(bad)

    def test_suggestion_does_not_consume(self):
        phone=Phone("https://relay.test")
        counts=dict.fromkeys(["poke","lift","throw","land","rebound"],0)
        fixture={"ok":True,"items":[{"counts":counts,"totals":{"poke":12},"key":"k-1"}]}
        with patch.object(phone,"send",return_value=fixture) as send:
            result=phone.call("petReports",limit=1)
            send.assert_called_once_with("/api/call",{"op":"petReports","limit":1})
            self.assertGreater(result["readAt"],0)
            self.assertIn("没戳",result["items"][0]["suggestedText"])
        with patch.object(phone,"send",return_value={"ok":True,"journalError":"SQLiteFullException","items":[{"counts":counts}]}):
            self.assertNotIn("suggestedText",phone.call("petReports")["items"][0])

    def test_sent_and_seen_never_reduce_the_opening_count(self):
        events=[dict(eventId=i+1,at=i*250,kind=kind,sentAt=55 if i<3 else None)
                for i,kind in enumerate(["poke"]*5+["lift","throw","land","rebound","rebound","open"])]
        groups=live_groups(events)
        self.assertEqual([4,5,6,7,8,9,10],groups[0]["eventIds"])
        self.assertEqual(2,groups[0]["counts"]["poke"])
        self.assertEqual(1,groups[0]["counts"]["throw"])
        self.assertEqual(2,groups[0]["counts"]["rebound"])
        counts={**groups[0]["counts"],"poke":5}
        text=opening_reply(counts)
        self.assertIn("5下",text)
        self.assertIn("1次",text)
        self.assertNotIn("2次",text)
        self.assertEqual(11,len(events))
        self.assertEqual("array",tool_spec("petSent")["inputSchema"]["properties"]["eventIds"]["type"])
        self.assertNotIn("maxItems",tool_spec("petSent")["inputSchema"]["properties"]["eventIds"])
        self.assertTrue(tool_spec("petLive")["annotations"]["readOnlyHint"])
        self.assertFalse(tool_spec("petSent")["annotations"]["readOnlyHint"])

    def test_incremental_watch_retries_reads_only_and_never_marks_any_delivery(self):
        from pet_watch import follow
        from unittest.mock import Mock
        phone=Mock()
        def page(n):
            return dict(ok=True,stream="a"*32,items=[dict(eventId=n)],next=n,more=False)
        phone.call.side_effect=[page(1),dict(ok=False,error="OFFLINE"),page(2),dict(ok=False,error="UNAUTHORIZED")]
        with patch("pet_watch.time.sleep"),patch("pet_watch.sys.stderr"):
            feed=follow(phone)
            self.assertEqual(1,next(feed)["next"])
            self.assertEqual(2,next(feed)["next"])
            with self.assertRaisesRegex(RuntimeError,"UNAUTHORIZED"):
                next(feed)
        self.assertTrue(all(x.args==("petLive",) for x in phone.call.call_args_list))
        self.assertEqual([0,1,1,2],[x.kwargs.get("after",0) for x in phone.call.call_args_list])

    def test_mcp_contract(self):
        for name in ["petReports","petEvents","petAck"]:
            spec=tool_spec(name)
            self.assertEqual(name!="petAck",spec["annotations"]["readOnlyHint"])
            props=spec["inputSchema"]["properties"]
            self.assertNotIn("display",props)
            self.assertEqual("integer",props["eventId" if name=="petAck" else "after"]["type"])
        self.assertEqual(["stream","eventId","receipt"],tool_spec("petAck")["inputSchema"]["required"])


class BindingTest(unittest.TestCase):
    def test_cloud_identity_is_stable_and_bound_to_one_registration(self):
        sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
        try:
            from prepare_controller import prepare
        finally:
            sys.path.pop(0)
        with TemporaryDirectory() as tmp:
            root=Path(tmp)
            device="DF1-"+"1"*64
            relay="https://relay.test"
            prepare(root,relay,device)
            session=root/"controller.session"
            saved=session.read_bytes()
            token=json.loads(saved)["token"]
            if os.name=="posix":
                self.assertEqual(0,session.stat().st_mode & 0o077)
            prepare(root,relay,device)
            self.assertEqual(saved,session.read_bytes())
            digest,expected=(root/"controller.pin").read_text().splitlines()
            self.assertEqual(digest,hashlib.sha256(token.encode()).hexdigest())
            self.assertEqual(expected,hashlib.sha256((relay+"\n"+device+"\n"+digest).encode()).hexdigest())
            self.assertNotIn(token,(root/"controller.pin").read_text())
            with self.assertRaises(ValueError):
                prepare(root,relay,"DF1-"+"2"*64)
            with self.assertRaises(ValueError):
                prepare(root,"https://another.test",device)
            self.assertEqual(saved,session.read_bytes())
            with patch.dict(os.environ,{"BRIDGE_SESSION":str(session)}):
                self.assertEqual(session,default_session())
            session.unlink()
            with self.assertRaises(ValueError):
                prepare(root,relay,device)
            self.assertFalse(session.exists())


class BoardTest(unittest.TestCase):
    def test_shared_verification_requires_permission_and_download_volume(self):
        with TemporaryDirectory() as tmp:
            folder=Path(tmp)
            saved=folder/"controller.session"
            saved.write_text(json.dumps(dict(origin="https://fixture.invalid",token="fixture")))
            trial=Trial(saved,folder)
            events=[]
            trial.record=lambda op,**kwargs: events.append((op,kwargs))
            permission=False
            path=None
            area="exchange"
            def call(op,**args):
                if op=="status":
                    return dict(ok=True,controllerBound=True,allFiles=permission)
                self.assertEqual((op,args["action"],args["path"]),("files","delete",path))
                self.assertEqual(args["storage"],"shared")
                return dict(ok=True)
            def transfer(args,upload=None,download=None):
                nonlocal path
                self.assertEqual(args["storage"],"shared")
                self.assertFalse(args["local"])
                self.assertRegex(args["path"],r"^Download/trial-[0-9a-f]{32}\.bin$")
                if upload:
                    path=args["path"]
                    self.sample=upload.read_bytes()
                else:
                    self.assertEqual(args["path"],path)
                    download.write_bytes(self.sample)
                return dict(ok=True,storage=area,transferred=len(self.sample))
            trial.phone.call=call
            trial.phone.transfer=transfer
            with self.assertRaisesRegex(RuntimeError,"ALL_FILES_PERMISSION_REQUIRED"):
                trial.check_files("shared")
            self.assertIsNone(path)
            permission=True
            with self.assertRaisesRegex(RuntimeError,"destination"):
                trial.check_files("shared")
            self.assertEqual(events[-1][0],"files_upload")
            area="shared"
            trial.check_files("shared")
            self.assertEqual(events[-2][1]["sha256"],hashlib.sha256(self.sample).hexdigest())
            self.assertEqual(events[-1][0],"files")
            self.assertEqual(list(folder.iterdir()),[saved])

    def test_dense_board_records_page_count_and_rejects_missing_cells(self):
        with TemporaryDirectory() as tmp:
            folder=Path(tmp)
            saved=folder/"controller.session"
            saved.write_text(json.dumps(dict(origin="https://fixture.invalid",token="fixture")))
            board=Trial(saved,folder)
            original=dict(pkg=BOARD,nodes=[dict(text="色板与混合表单",bounds=[0,0,50,50])])
            board.view=original
            cells=[dict(text="#%06X"%n) for n in range(1920)]
            events=[]
            board.record=lambda op,**data: events.append((op,data))
            def fake(op,**args):
                if op=="tap":
                    board.view=dict(pkg=BOARD,nodes=[dict(text="色板 · 1920 色")])
                elif op=="state":
                    if args.get("partial"):
                        return dict(nodes=cells[:100],truncated=True)
                    return dict(nodes=cells,nodePages=2,truncated=False)
                elif op=="back":
                    board.view=original
            board.call=fake
            board.read_dense_board()
            self.assertEqual(1920,events[-1][1]["colors"])
            self.assertEqual(2,events[-1][1]["pages"])
            cells.pop()
            with self.assertRaises(RuntimeError):
                board.read_dense_board()


class ProtocolTest(unittest.TestCase):
    @patch("bridge.time.sleep")
    def test_wait_for_interactive_screen_and_bound_accessibility(self, sleep):
        phone = Phone("https://test.invalid","fixture")
        replies = iter([dict(ok=False,error="OFFLINE"),
                        dict(ok=True,screenPaused=True),
                        dict(ok=True,screenPaused=False,accessibilityReady=False),
                        dict(ok=True),dict(ok=False,error="SCREEN_PAUSED"),
                        dict(ok=True),dict(ok=True,frame="awake",nodes=[])])
        calls = []
        def send(path, q):
            calls.append(q["op"])
            return next(replies)
        phone.send = send
        self.assertEqual(phone.call("resume")["frame"], "awake")
        self.assertEqual(calls, ["status"]*4+["screen","status","screen"])

    def test_revocation_ends_wait(self):
        phone = Phone("https://test.invalid","fixture")
        phone.send = lambda path, q: dict(ok=False,error="UNAUTHORIZED")
        self.assertEqual(phone.call("resume")["error"],"UNAUTHORIZED")

    def test_auto_read_all_pages_without_replaying_tap(self):
        batches = iter([["one"],["two"],["three"]])
        calls = []
        def send(path,q):
            calls.append(q["op"])
            self.assertEqual(q.get("display"),1)
            part = next(batches)
            return dict(ok=True,frame="fixed",nodes=part,truncated=part!=["three"],roundTripMs=1)
        phone = Phone("https://test.invalid","fixture")
        phone.send = send
        result = phone.call("tap",display=1,x=0,y=0)
        self.assertEqual(calls,["tap","nodes","nodes"])
        self.assertEqual(result["nodes"],["one","two","three"])
        self.assertFalse(result["truncated"])
        self.assertEqual(3,result["nodePages"])

    def test_transfer_binary_empty_and_exact_chunk(self):
        phone = Phone("https://test.invalid","fixture")
        store = bytearray()
        def send(path,q):
            if q["action"]=="write":
                if not q.get("append"):
                    store.clear()
                block = base64.b64decode(q["base64"],validate=True)
                store.extend(block)
            else:
                block = store[q["offset"]:q["offset"]+q["length"]]
            return dict(ok=True,bytes=len(block),base64=base64.b64encode(block).decode(),roundTripMs=1)
        phone.send=send
        with TemporaryDirectory() as root:
            src, dst = Path(root)/"src", Path(root)/"dst"
            for size in (0,524288,1048580):
                data=(bytes(range(256))*4097)[:size]
                src.write_bytes(data)
                self.assertEqual(phone.transfer({"path":"test"},upload=src)["transferred"],size)
                self.assertEqual(phone.transfer({"path":"test"},download=dst)["transferred"],size)
                self.assertEqual(data,dst.read_bytes())


if __name__ == "__main__":
    unittest.main()
