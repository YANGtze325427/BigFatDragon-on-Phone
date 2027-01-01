"""Real board exercise. Reuses an existing session and leaves sharing running."""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
import datetime as dt
import hashlib
import json
from pathlib import Path
import re
import secrets
import time

from bridge import Phone, default_session

BOARD = "cn.dafeilong.practice"
FIELDS = """id ok error dispatched systemFeedback feedback stage observation observationError
outcome imageError nodeError ocrError width height rotation display pkg visited truncated
version versionCode captureMode controllerBound dotRoute inFlight inFlightMs launchMs launchPending petVisible petError petX petY petState petFrame petMotions petDrags petPokes petOpens petBounces petLandings petContact petCaptures petReleases allApps allFiles storage restored processId taskRemovedAt projectionStop projectionStopAt
exitReason exitAt lastStop lastStopAt model api cellular wifi vpn connections recoveryMs screenPaused accessibilityReady
deviceMs roundTripMs waitMs capturedAt""".split()


def center(node):
    l, t, r, b = node["bounds"]
    return {"x": (l+r)//2, "y": (t+b)//2}


class Trial:
    def __init__(self, session, folder):
        self.session = session
        saved = json.loads(session.read_text("utf8"))
        self.phone = Phone(saved["origin"], saved["token"], saved.get("device", "personal"))
        self.folder = folder
        folder.mkdir(parents=True, exist_ok=True)
        self.view = {}

    def record(self, op, **data):
        entry = dict(at=dt.datetime.now(dt.timezone.utc).isoformat(timespec="milliseconds"), op=op, **data)
        with (self.folder/"events.jsonl").open("a", encoding="utf8") as f:
            f.write(json.dumps(entry, ensure_ascii=False)+"\n")
        print(json.dumps(entry, ensure_ascii=False), flush=True)

    def call(self, op, **args):
        if op in ("tap","swipe","text","back") and self.view.get("frame"):
            args["frame"] = self.view["frame"]
        r = self.phone.call(op, **args)
        info = {k:r[k] for k in FIELDS if k in r}
        if "nodes" in r:
            info["count"] = len(r["nodes"])
        self.record(op, **info)
        if r.get("frame"):
            self.view = r
        if not r.get("ok"):
            raise RuntimeError(op+" "+r.get("error","failed"))
        return r

    def find(self, predicate):
        if isinstance(predicate, str):
            label = predicate
            predicate = lambda n: n.get("text") == label
        for attempt in range(3):
            if self.view.get("pkg")==BOARD:
                item = next((n for n in self.view.get("nodes",[]) if predicate(n)),None)
                if item:
                    return item
            if attempt<2:
                self.call("screen")
        raise RuntimeError("Target not observed on the practice board")

    def check_image(self, stem):
        r = self.view
        if r.get("pkg")!=BOARD:
            raise RuntimeError("Unexpected foreground")
        key = "png" if r.get("png") else "jpeg"
        image = base64.b64decode(r[key],validate=True)
        name = stem+(".png" if key=="png" else ".jpg")
        (self.folder/name).write_bytes(image)
        self.record("image", image=name, sha256=hashlib.sha256(image).hexdigest(), bytes=len(image))

    def concurrent_status(self,start):
        def fresh(_):
            saved=json.loads(self.session.read_text("utf8"))
            return Phone(saved["origin"],saved["token"],saved.get("device","personal")).call("status")
        with ThreadPoolExecutor(max_workers=3) as pool:
            replies=list(pool.map(fresh,range(3)))
        for reply in replies:
            self.record("parallel_status",**{k:reply[k] for k in FIELDS if k in reply})
        same=all(r.get("ok") and r.get("controllerBound") and r.get("processId")
                 and r["processId"]==start.get("processId") and r.get("connections")==start.get("connections")
                 for r in replies)
        if not same or len({r.get("id") for r in replies if r.get("id")})!=3:
            raise RuntimeError("Concurrent replies did not identify the same phone connection")

    def read_dense_board(self):
        item=self.find("色板与混合表单")
        self.call("tap",partial=True,**center(item))
        self.find("色板 · 1920 色")
        first=self.call("state",partial=True)
        all_nodes=self.call("state")
        colors=[n for n in all_nodes.get("nodes",[]) if re.fullmatch("#[0-9A-F]{6}",n.get("text",""))]
        self.record("dense_observed",firstCount=len(first.get("nodes",[])),
            firstTruncated=first.get("truncated"),pages=all_nodes.get("nodePages",1),
            colors=len(colors),truncated=all_nodes.get("truncated"),error=all_nodes.get("nodeError"))
        if len(colors)!=1920 or all_nodes.get("truncated") or all_nodes.get("nodeError"):
            raise RuntimeError("Incomplete color grid")
        self.call("back")
        self.find("色板与混合表单")

    def check_files(self, storage):
        if storage=="shared":
            start=self.call("status")
            if not start.get("controllerBound") or not start.get("allFiles"):
                raise RuntimeError("ALL_FILES_PERMISSION_REQUIRED")
        elif storage!="exchange":
            raise ValueError("Unsupported test area")
        name="trial-"+secrets.token_hex(16)+".bin"
        sample=secrets.token_bytes(524321)
        src=self.folder/(name+".src")
        dest=self.folder/(name+".read")
        args=dict(path=("Download/" if storage=="shared" else "")+name,storage=storage,local=storage=="exchange")
        try:
            src.write_bytes(sample)
            sent=self.phone.transfer(args,upload=src)
            wrote=sent.get("ok") and sent.get("storage")==storage and sent.get("transferred")==len(sample)
            self.record("files_upload",ok=bool(wrote),storage=sent.get("storage"),transferred=sent.get("transferred"),
                        roundTripMs=sent.get("roundTripMs"),error=sent.get("error"))
            if not wrote:
                raise RuntimeError(sent.get("error","Upload destination or length unconfirmed"))
            received=self.phone.transfer(args,download=dest)
            verified=received.get("ok") and received.get("storage")==storage and dest.read_bytes()==sample
            self.record("files_download",ok=bool(verified),storage=received.get("storage"),transferred=received.get("transferred"),
                        sha256=hashlib.sha256(sample).hexdigest(),roundTripMs=received.get("roundTripMs"),error=received.get("error"))
            if not verified:
                raise RuntimeError(received.get("error","Download destination or bytes differ"))
            self.call("files",action="delete",**args)
        finally:
            src.unlink(missing_ok=True)
            dest.unlink(missing_ok=True)

    def run(self, mobile=False, reconnect=False, extended=False):
        start = self.call("status")
        if mobile and (not start.get("cellular") or start.get("wifi")):
            raise RuntimeError("Expected cellular data with Wi-Fi off")
        if reconnect:
            self.call("reconnect")
            recovered = self.call("resume")
            if recovered["connections"] <= start["connections"]:
                raise RuntimeError("A new transport was not observed")
        if extended:
            self.concurrent_status(self.call("status") if reconnect else start)
        phrase = "小龙"+str(10000+secrets.randbelow(90000))
        self.call("launch",pkg=BOARD)
        self.call("tap",**center(self.find(lambda n:n.get("editable"))))
        self.find(lambda n:n.get("editable") and n.get("focused"))
        self.call("text",text=phrase)
        self.find(lambda n:n.get("editable") and n.get("text")==phrase)
        self.call("tap",**center(self.find("确认文字")))
        self.find("已确认 "+phrase)
        if extended:
            pad = self.find("手势测试区")
            self.call("hold",ms=850,**center(pad))
            held = self.find(lambda n:n.get("text","").startswith("手势 1 指"))
            result = held["text"]
            self.record("hold_observed",value=result)
            if int(re.search(r"(\d+) ms",result).group(1)) < 700:
                raise RuntimeError("Short hold")
            x, y = center(held).values()
            delta = (held["bounds"][2]-held["bounds"][0])//4
            self.call("gesture",strokes=[dict(ms=650,points=[[x+i*20,y],[x+i*delta//2,y-20],[x+i*delta,y]]) for i in (-1,1)])
            result = self.find(lambda n:n.get("text","").startswith("手势 2 指"))["text"]
            self.record("multitouch_observed",value=result)
            self.call("screen",format="png",ocr=True)
            self.check_image("gesture-"+phrase)
            lines = self.view.get("ocr",[])
            match=any(phrase in n["text"].replace(" ","") for n in lines)
            self.record("ocr_observed",count=len(lines),match=match)
            if not match:
                raise RuntimeError("OCR did not recognize the board phrase")
            self.check_files("exchange")
        for _ in range(5):
            if self.view.get("pkg") != BOARD:
                raise RuntimeError("Board unavailable")
            x, h = self.view["width"]//2, self.view["height"]
            self.call("swipe",x=x,y=h*78//100,x2=x,y2=h//4,ms=450)
            self.call("screen")
            if any(n["text"]=="验收完成 "+phrase for n in self.view.get("nodes",[])):
                self.check_image("proof-"+phrase)
                if extended:
                    self.read_dense_board()
                finish = self.call("status")
                if mobile and (not finish.get("cellular") or finish.get("wifi")):
                    raise RuntimeError("Transport changed during mobile test")
                self.record("proof",word=phrase,verified=True,connections=finish["connections"])
                return
        raise RuntimeError("End of board not observed")


if __name__=="__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--session",type=Path,default=default_session())
    p.add_argument("--output",type=Path,default=Path("evidence")/time.strftime("%Y%m%d-%H%M%S"))
    p.add_argument("--files-only",choices=("shared","exchange"),help="Verify file transfer without touching the foreground")
    for name in ("mobile","reconnect","extended"):
        p.add_argument("--"+name,action="store_true")
    a = p.parse_args()
    trial=Trial(a.session,a.output)
    if a.files_only:
        trial.check_files(a.files_only)
    else:
        trial.run(a.mobile,a.reconnect,a.extended)
