"""Receive pet events as JSON Lines without sending or acknowledging chat."""
import argparse
import json
import os
import sys
import time
from pathlib import Path
from bridge import Phone, default_session


def follow(phone, stream=None, after=0, interval=1.0):
    if interval<=0 or after<0 or (after and not stream):
        raise ValueError("Supply a positive interval and a matching stream for after")
    delay=interval
    while True:
        request={"limit":50}
        if stream:
            request.update(stream=stream,after=after)
        page=phone.call("petLive",**request)
        if not page.get("ok"):
            error=page.get("error","RESULT_UNKNOWN")
            if error not in {"OFFLINE","STATUS_TIMEOUT","RESULT_UNKNOWN","TRANSPORT_CHANGED"}:
                raise RuntimeError(error)
            print(json.dumps({"error":error,"retrySeconds":delay}),file=sys.stderr,flush=True)
            time.sleep(delay)
            delay=min(max(20,interval),delay*2)
            continue
        delay=interval
        if stream and stream!=page["stream"]:
            raise RuntimeError("PET_STREAM_CHANGED")
        stream=page["stream"]
        if page["items"]:
            yield page
            after=page["next"]
        if not page["more"]:
            time.sleep(interval)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--session",type=Path,default=default_session())
    p.add_argument("--stream")
    p.add_argument("--after",type=int,default=0)
    p.add_argument("--interval",type=float,default=1)
    args=p.parse_args()
    saved=json.loads(args.session.read_text("utf-8")) if args.session.is_file() else {}
    origin=os.environ.get("BRIDGE_URL") or saved.get("origin")
    device=os.environ.get("BRIDGE_DEVICE") or saved.get("device","personal")
    same=origin==saved.get("origin") and device==saved.get("device","personal")
    token=os.environ.get("BRIDGE_TOKEN") or (saved.get("token") if same else None)
    if not origin or not token:
        p.error("Controller session required")
    phone=Phone(origin,token,device)
    for page in follow(phone,args.stream,args.after,args.interval):
        print(json.dumps(page),flush=True)


if __name__=="__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
