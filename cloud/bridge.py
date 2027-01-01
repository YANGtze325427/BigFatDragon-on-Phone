"""Dafeilong personal phone bridge. Python 3.10+, standard library only."""
import argparse
import base64
import datetime as dt
import http.client
import json
import os
from pathlib import Path
import tempfile
import sys
import time
from urllib import request, error, parse


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def pet_reply(counts):
    """Describe one fixed interval only. Neither delivery nor acknowledgement."""
    labels = {"poke":"肚皮被戳了{}下", "lift":"被拎起来{}次", "throw":"被抛出去{}次",
              "land":"摔在地上{}次", "rebound":"落地弹起来{}次"}
    if not isinstance(counts,dict) or any(type(counts.get(k)) is not int or counts[k]<0 for k in labels):
        raise ValueError("PET_COUNTS_INVALID")
    details=[s.format(counts[k]) for k,s in labels.items() if counts[k]]
    if not details:
        return "你来啦，龙龙探头～"
    actions="，还".join(details)
    if counts["throw"] or counts["land"]:
        return f"呜，龙龙要告状！我{actions}。快揉揉我的小肚皮……"
    if counts["poke"]:
        return f"哎哟，龙龙的{actions}。肚皮都要笑出声啦～"
    return f"龙龙{actions}，要抱抱！"


def opening_reply(counts):
    """Double taps always cover the entire interval, including previously mentioned actions."""
    pet_reply(counts)  # validate the full frozen counter set
    poke, thrown = counts["poke"], counts["throw"]
    if not poke and not thrown:
        return "这回没戳我，也没把我扔出去，龙龙来贴贴～"
    if not thrown:
        return f"哎哟，我的小肚皮被戳了{poke}下！这回倒是没被扔出去～"
    if not poke:
        return f"呜，肚皮没挨戳，可龙龙被抛出去了{thrown}次！求抱抱……"
    return f"龙龙要告状！我的肚皮被戳了{poke}下，还被抛出去了{thrown}次。快给我揉揉嘛～"


def live_groups(items):
    """Offer optional bursts, keeping the independent raw events and IDs intact."""
    groups=[]
    group=None
    for row in items:
        if row["kind"]=="open" or row.get("sentAt"):
            group=None
            continue
        if group is None or not 0<=row["at"]-group["lastAt"]<=1800:
            group={"eventIds":[],"counts":dict.fromkeys(("poke","lift","throw","land","rebound"),0)}
            groups.append(group)
        group["counts"][row["kind"]]+=1
        group["eventIds"].append(row["eventId"])
        group["lastAt"]=row["at"]
    for group in groups:
        group["suggestedText"]=pet_reply(group["counts"])
    return groups


class Phone:
    def __init__(self, origin, token=None, device="personal"):
        url = parse.urlsplit(origin)
        local = url.hostname in ("localhost", "127.0.0.1") and url.scheme == "http"
        if not url.hostname or url.username or url.password or url.path not in ("", "/") or url.query or url.fragment or (not local and url.scheme != "https"):
            raise ValueError("HTTPS origin required")
        self.origin = origin.rstrip("/")
        self.http = request.build_opener(NoRedirect)
        self.token = token
        self.device = device

    def send(self, path, payload=None):
        headers = {"X-Device": self.device, "Content-Type": "application/json", "User-Agent": "Dafeilong/1.0"}
        if path == "/api/call":
            if not self.token:
                raise ValueError("CONTROLLER_REQUIRED")
            headers["Authorization"] = "Bearer " + self.token
        data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode()
        start = time.monotonic()
        req = request.Request(self.origin + path, data=data, headers=headers)
        try:
            try:
                # Read-only diagnostics have a 15 s server deadline. A broken
                # route must not block the next poll. Leave gestures unbounded.
                diag = (payload or {}).get("op") in ("status","petReports","petEvents","petLive")
                res = self.http.open(req,timeout=20) if diag else self.http.open(req)
            except error.HTTPError as exc:
                res = exc
            with res:
                try:
                    r = json.load(res)
                except (ValueError, UnicodeError):
                    r = {"ok": False, "error": "RESULT_UNKNOWN", "httpStatus": res.status}
        except (OSError, ValueError, http.client.HTTPException):
            r = {"ok": False, "error": "RESULT_UNKNOWN"}
        r["roundTripMs"] = round((time.monotonic()-start)*1000)
        return r

    def wait_ready(self):
        """Wait for the same authorization, using reads only."""
        delay = .3
        start = time.monotonic()
        while True:
            status = self.send("/api/call", {"op": "status"})
            available = status.get("ok") and not status.get("screenPaused") and status.get("accessibilityReady") is not False
            terminal = not status.get("ok") and status.get("error") not in ("OFFLINE","STATUS_TIMEOUT","RESULT_UNKNOWN","SCREEN_PAUSED","ACCESSIBILITY_RECONNECTING")
            if available or terminal:
                status["waitMs"] = round((time.monotonic()-start)*1000)
                return status
            time.sleep(delay)
            delay = min(5, delay * 1.6)

    def transfer(self, params, *, upload=None, download=None):
        # Leave headroom for base64 and platform WebSocket buffers. There is
        # no aggregate size cap. An ambiguous write must not be sent twice.
        chunk = 512 * 1024
        total = elapsed = 0
        def result(reply):
            reply["roundTripMs"] = elapsed
            reply["transferred"] = total
            return reply
        args = dict(params)
        if upload is not None:
            args.update(action="write")
            args.pop("text",None)
            with upload.open("rb") as source:
                while True:
                    data = source.read(chunk)
                    if not data and total:
                        break
                    args.update(base64=base64.b64encode(data).decode("ascii"))
                    r = self.call("files",**args)
                    elapsed += r["roundTripMs"]
                    if not r.get("ok"):
                        return result(r)
                    if r.get("bytes") != len(data):
                        return result(dict(r,ok=False,error="WRITE_NOT_CONFIRMED"))
                    total += len(data)
                    args["append"] = True
                    if len(data) < chunk:
                        break
            return result(r)
        offset = args.get("offset",0)
        remaining = args.get("length")
        args.update(action="read",binary=True)
        fd, tmp = tempfile.mkstemp(prefix=".dafeilong-",dir=download.parent)
        try:
            with os.fdopen(fd,"wb") as dst:
                while True:
                    n = chunk if remaining is None else min(remaining,chunk)
                    args.update(offset=offset+total,length=n)
                    r = self.call("files",**args)
                    elapsed += r["roundTripMs"]
                    if not r.get("ok"):
                        return result(r)
                    data = base64.b64decode(r.pop("base64"),validate=True)
                    if r.get("bytes") != len(data):
                        return result(dict(r,ok=False,error="READ_NOT_CONFIRMED"))
                    dst.write(data)
                    total += len(data)
                    if remaining is not None:
                        remaining -= len(data)
                    if len(data)<n or remaining==0 or not n:
                        break
            os.replace(tmp,download)
            r["download"]=str(download)
            return result(r)
        finally:
            Path(tmp).unlink(missing_ok=True)

    def call(self, op, **args):
        if op=="resume":
            start=time.monotonic()
            while True:
                check=self.wait_ready()
                if not check.get("ok"):
                    return check
                # A screen lock or network transition can race a successful status.
                # Only read again. No preceding mutation is replayed.
                view=self.call("screen", **args)
                if view.get("error") not in ("SCREEN_PAUSED","ACCESSIBILITY_RECONNECTING","OFFLINE","TRANSPORT_CHANGED"):
                    view["waitMs"]=round((time.monotonic()-start)*1000)
                    return view
                time.sleep(.3)
        if op == "verify":
            pkg, contains = args.get("pkg"), args.get("contains")
            if not pkg and not contains:
                raise ValueError("Supply pkg or contains")
            r = self.call("screen", partial=True, display=args.get("display",0))
            if r["ok"]:
                matches = not pkg or r.get("pkg") == pkg
                observed = matches and (not contains or any(contains in n.get("text","") for n in r["nodes"]))
                while matches and contains and not observed and r.get("truncated"):
                    more = self.call("nodes",frame=r["frame"],display=r.get("display",args.get("display",0)))
                    r["roundTripMs"] += more.get("roundTripMs",0)
                    if not more.get("ok"):
                        r.update(ok=False, error=more.get("error","PARTIAL_READ"), verified=False)
                        return r
                    r["truncated"] = more["truncated"]
                    r["visited"] = more["visited"]
                    matched = next((n for n in more["nodes"] if contains in n.get("text","")),None)
                    if matched is not None:
                        r["matchedNode"] = matched
                        observed = True
                r["verified"] = observed
                if not observed:
                    r.update(ok=False, error="EXPECTATION_NOT_OBSERVED")
            return r
        if op == "swipe":
            args.setdefault("ms", 450)
        partial = args.pop("partial", False)
        r = self.send("/api/call", {**args, "op": op})
        if op=="petLive" and r.get("ok"):
            r["readAt"]=time.time_ns()//1_000_000
            r["groups"]=live_groups(r["items"])
        if op=="petReports" and r.get("ok"):
            r["readAt"]=time.time_ns()//1_000_000
            if not r.get("journalError"):
                for item in r["items"]:
                    item["suggestedText"]=opening_reply(item["counts"])
        if not partial and op != "nodes" and r.get("frame"):
            while r.get("truncated"):
                more = self.send("/api/call", {"op":"nodes", "frame":r["frame"],"display":r.get("display",args.get("display",0))})
                r["roundTripMs"] += more["roundTripMs"]
                if not more.get("ok"):
                    r["nodeError"] = more.get("error","PARTIAL_READ")
                    break
                r["nodes"].extend(more["nodes"])
                r["nodePages"]=r.get("nodePages",1)+1
                for name in ("truncated","visited","masked"):
                    r[name] = more.get(name)
                if not r["truncated"]:
                    r.pop("truncation",None)
        if op == "disconnect" and r["ok"]:
            self.token = None
        return r


TOOLS = {
    "petLive": ("实时增量动作。按 stream 和 after 续读，groups 可合并吐槽。仅在主动消息已送达时标记相关动作，独立于双击账单。","stream? after? limit?"),
    "petSent": ("仅标记主动告状消息实际提及的动作 ID，receipt 为真实消息 ID。不改变双击账单和累计次数。","stream eventIds receipt"),
    "petReports": ("按顺序读双击打开和当次动作，按 key 去重。suggestedText 仅供撰写告状消息，读取不确认。", "stream? after? limit?"),
    "petEvents": ("按序读取未确认的桌宠动作和时间。续页同时带 stream 和上一页 next 作为 after", "stream? after? limit?"),
    "petAck": ("仅在原 Dot 消息真实送达后，按序确认最早的打开，receipt 填平台消息 ID。不可使用测试或推测值。", "stream eventId receipt"),
    "files": ("列目录、读写文件、建目录或删除指定条目。storage 可选 shared、tree 或 exchange，volume 可指定卷", "action? path? text? base64? binary? mime? offset? length? append? local? storage? volume?"),
    "clipboard": ("读取手机剪贴板文字，提供 text 时写入", "text?"),
    "ocr": ("在手机上识别画面中的中文、拉丁文字和坐标", "partial?"),
    "bubble": ("桌宠气泡显示一条消息；只在 Dot 对话外堆积，messageId 可用于去重。","text messageId?"),
    "attention": ("需要用户手动点时通知一下，text 填实际位置；mode=haptic（默认触感）、strong（长震）或 notification（通知）。","text? mode?"),
    "status": ("读取设备、网络、重连次数和已授权应用", ""),
    "resume": ("等原会话恢复并返回新画面，无需重发上次操作", "format? quality? partial? ocr?"),
    "screen": ("按需读实时画面和控件，用所选显示器的截图像素定位", "format? quality? partial?"),
    "state": ("只读可访问界面和最新坐标系，不传图", "partial?"),
    "nodes": ("接着读取该帧下一批控件，直到 truncated 为 false", "frame"),
    "launch": ("启动已授权的应用。系统设置可选 panel 为 wifi 或 wireless", "pkg panel?"),
    "mobileProbe": ("用手机的移动网络检查当前中继可达性，保留 Wi-Fi 连接", ""),
    "tap": ("按坐标点按一次，核对返回的画面", "frame? x y ms?"),
    "taps": ("连续点按已知坐标：龙娘保持抓住小龙，依序点击，最后松爪，返回最终画面。", "points ms?"),
    "swipe": ("从起点滑到终点，时长以毫秒计", "frame? x y x2 y2 ms?"),
    "text": ("向焦点输入框写入，模式 replace、append、insert", "frame? text mode?"),
    "hold": ("在坐标处长按，可指定毫秒数", "x y ms?"),
    "gesture": ("每根手指一条路径，points 为坐标对数组，start 和 ms 为毫秒", "strokes"),
    "home": ("回桌面",""),
    "recents": ("最近任务",""),
    "notifications": ("打开通知栏",""),
    "quickSettings": ("打开快捷设置",""),
    "back": ("返回上一页并读回", "frame?"),
    "verify": ("重新截图，断言前台包名或可读文字。至少指定一项", "pkg? contains?"),
    "reconnect": ("要求手机重新连接中继，保留会话。随后用 status 检查连接次数和恢复耗时。", ""),
    "disconnect": ("结束当前授权，须手机重新授权后才能恢复", "")
}


def tool_spec(name):
    title, fields = TOOLS[name]
    if name not in ("files","clipboard","status","attention","bubble","mobileProbe","disconnect","reconnect","petReports","petEvents","petAck","petLive","petSent"):
        fields+=" display?"
    if name in ("tap","taps","launch","gesture","swipe","hold","back","text","home","recents","notifications","quickSettings"):
        fields+=" format? quality? partial? ocr?"
    if name=="screen":
        fields+=" ocr?"
    props, required = {}, []
    for raw in fields.split():
        k = raw.rstrip("?")
        if k=="eventIds":
            props[k]={"type":"array","minItems":1,"items":{"type":"integer","minimum":1}}
        elif k=="points":
            props[k]={"type":"array","minItems":1,"items":{"type":"array","minItems":2,"maxItems":2,"items":{"type":"integer","minimum":0}}}
        elif k=="strokes":
            props[k]={"type":"array","items":{"type":"object","required":["ms","points"],"properties":{
                "start":{"type":"integer"},"ms":{"type":"integer"},"points":{"type":"array","items":{
                    "type":"array","minItems":2,"maxItems":2,"items":{"type":"integer"}}}}}}
        else:
            props[k] = {"type": "integer" if k in ("x","y","x2","y2","ms","quality","offset","length","display","after","limit","eventId") else "boolean" if k in ("partial","binary","append","local","ocr") else "string"}
        if k == raw:
            required.append(k)
    return {"name":name, "description":title, "inputSchema":{"type":"object",
            "properties":props, "required":required, "additionalProperties":False},
            "annotations":{"readOnlyHint":name in ("status","screen","state","nodes","verify","ocr","resume","petReports","petEvents","petLive")}}


def serve(phone):
    for line in sys.stdin:
        req = {}
        try:
            req = json.loads(line)
            method = req["method"]
            if "id" not in req:
                continue
            if method == "initialize":
                version = req.get("params",{}).get("protocolVersion")
                if version not in ("2024-11-05","2025-03-26","2025-06-18","2025-11-25"):
                    version = "2025-06-18"
                result = {"protocolVersion":version,"capabilities":{"tools":{}},
                    "serverInfo":{"name":"dafeilong","version":"1.0"},
                    "instructions":"复用当前连接。按用户指令操作，核对回读。结果未知时只读屏核实。仅在用户要求停止共享时调用 disconnect。实时动作按 petLive 的 key 去重，主动告状只标记已发动作 petSent。双击按 petReports 的 key 去重，完整汇报上次双击以来的 poke 和 throw 次数，不扣除已读或主动告状。先核对原 Dot 消息，再用其真实消息 ID 调用 petAck。"}
            elif method == "ping":
                result = {}
            elif method == "tools/list":
                result = {"tools":[tool_spec(k) for k in TOOLS]}
            elif method == "tools/call":
                p = req["params"]
                name, args = p["name"],p.get("arguments",{})
                schema = tool_spec(name)["inputSchema"]
                if set(args)-schema["properties"].keys() or set(schema["required"])-args.keys():
                    raise ValueError()
                r = phone.call(name, **args)
                mime="image/png" if "png" in r else "image/jpeg"
                image = r.pop("png",None) or r.pop("jpeg",None)
                content = [{"type":"text","text":json.dumps(r, ensure_ascii=False)}]
                if image:
                    content.append({"type":"image","mimeType":mime,"data":image})
                result = {"content":content,"isError":not r["ok"]}
            else:
                raise LookupError()
            answer = {"result":result}
        except Exception as exc:
            answer = {"error":{"code":-32601 if type(exc) is LookupError else -32602, "message":"Invalid method, arguments or session"}}
        print(json.dumps({"jsonrpc":"2.0","id":req.get("id") if isinstance(req,dict) else None,**answer}, ensure_ascii=False),flush=True)


def default_session():
    private = Path(__file__).resolve().parents[1]/".private"/"controller.session"
    return Path(os.environ.get("BRIDGE_SESSION", private if private.is_file() else Path.home()/".dafeilong-session"))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("op",choices=["health","mcp",*TOOLS])
    p.add_argument("--device",default=os.environ.get("BRIDGE_DEVICE"))
    p.add_argument("--url",default=os.environ.get("BRIDGE_URL"))
    p.add_argument("--upload",type=Path,help="local file to send with files / write")
    p.add_argument("--download",type=Path,help="save the bytes returned by files / read")
    p.add_argument("--session",type=Path,default=default_session())
    p.add_argument("--args",default="{}",help="JSON object or - to read stdin")
    p.add_argument("--image",type=Path,help="explicitly save this one frame")
    p.add_argument("--record",type=Path,help="append non-content timing evidence")
    a=p.parse_args()
    saved={}
    if a.session.is_file():
        saved=json.loads(a.session.read_text("utf8"))
    url=a.url or saved.get("origin")
    if not url:
        p.error("Provide the controller session or a relay URL for health")
    device=a.device or saved.get("device","personal")
    owned=saved.get("origin")==url and saved.get("device","personal")==device
    phone=Phone(url,os.environ.get("BRIDGE_TOKEN") or (saved.get("token") if owned else None),device)
    if a.op=="health":
        r=phone.send("/health")
        r["ok"]=r.get("service")=="dafeilong" and r.get("ready") is True
    elif a.op=="mcp":
        if not phone.token:
            p.error("Controller session required")
        return serve(phone)
    else:
        params=json.loads(sys.stdin.read() if a.args=="-" else a.args)
        if a.upload or a.download:
            if a.op!="files" or (a.upload and a.download):
                p.error("Use files with either --upload or --download")
            r=phone.transfer(params,upload=a.upload,download=a.download)
        else:
            r=phone.call(a.op,**params)
    jpeg=r.pop("png",None) or r.pop("jpeg",None)
    if a.image and jpeg:
        with a.image.open("wb") as f:
            f.write(base64.b64decode(jpeg,validate=True))
        r["image"]=str(a.image)
    if a.record:
        keys="id ok error feedback display nodeError ocrError dispatched systemFeedback outcome observation stage observationError imageError truncated nodePages nodeOffset visited masked target pkg version versionCode captureMode controllerBound allApps allFiles launchPending petVisible petError petWindowAttached petWindowVisible petWindowState petWindowCreates petWindowCheckedAt petWindowLastIssue petX petY petState petFrame petMotions petDrags petPokes petOpens petBounces petLandings petContact petCaptures petReleases transferred storage dotRoute queuedBehind pendingMs inFlight inFlightMs launchMs screenPaused accessibilityReady restored processId exitReason exitAt lastStop lastStopAt projectionStop projectionStopAt taskRemovedAt model api cellular wifi vpn connections recoveryMs width height rotation capturedAt frame roundTripMs deviceMs verified readAt pending acked more next journalError".split()
        entry={"at":dt.datetime.now(dt.timezone.utc).isoformat(),"op":a.op,"origin":phone.origin,
               **{k:r[k] for k in keys if k in r}}
        with a.record.open("a",encoding="utf8") as f:
            f.write(json.dumps(entry)+"\n")
    print(json.dumps(r,ensure_ascii=False))
    return 0 if r.get("ok") else 1


if __name__=="__main__":
    if sys.stdout.encoding.lower()!="utf-8":
        sys.stdout.reconfigure(encoding="utf-8")
    raise SystemExit(main())
