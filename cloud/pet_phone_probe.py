"""Read-only ADB evidence. Use one registered, already authorized phone.
Only aggregate metrics and the two pet windows are emitted. No app changes.
"""
import argparse
import json
import re
import subprocess
import time
from pathlib import Path

PKG = "cn.dafeilong.bridge"


def metric(text, pattern):
    m = re.search(pattern, text, re.M | re.I)
    return int(m[1]) if m else None


def windows(text):
    # Do not count the activity, accessibility service or a stale token in recent history.
    rows = {}
    for name, title in [("dragon", "手机大肥龙"), ("patch", "大肥龙接触效果")]:
        matches = []
        for section in re.split(r"(?m)^\s*Window #\d+\s+Window\{", text)[1:]:
            if not re.search(r"\s" + title + r"}", section.splitlines()[0]):
                continue
            is_overlay = bool(re.search(r"\b(?:ty|type)=(?:ACCESSIBILITY_OVERLAY|2032)\b", section))
            surface = re.search(r"\bmHasSurface=(true|false)", section)
            shown = re.search(r"\bisVisible=(true|false)", section)
            matches.append(dict(overlay=is_overlay,
                                surface=surface[1]=="true" if surface else None,
                                visible=shown[1]=="true" if shown else None))
        rows[name] = matches
    return rows


def aggregate(mem, gfx, battery, cpu):
    total = metric(gfx, r"Total frames rendered:\s*(\d+)")
    slow = metric(gfx, r"Janky frames:\s*(\d+)")
    pss = metric(mem, r"TOTAL PSS:\s*(\d+)")
    if pss is None:
        pss = metric(mem, r"^\s*TOTAL\s+(\d+)\s+")
    usage = re.search(r"(?m)^\s*([\d.]+)%\s+\d+/" + re.escape(PKG) + r":",cpu)
    return dict(pssKiB=pss, rssKiB=metric(mem,r"TOTAL RSS:\s*(\d+)"),
                views=metric(mem,r"Views:\s*(\d+)"), roots=metric(mem,r"ViewRootImpl:\s*(\d+)"),
                cpuSamplePct=float(usage[1]) if usage else None,
                frames=total, janky=slow, p95ms=metric(gfx,r"95th percentile:\s*(\d+)ms"),
                batteryLevel=metric(battery,r"^\s*level:\s*(\d+)"),
                plugged=bool(re.search(r"(?:AC|USB|Wireless|Dock) powered: true",battery)) if battery else None,
                deviceChargeCounter=metric(battery,r"Charge counter:\s*(-?\d+)"))


def sample(adb, verbose):
    errors = []
    def shell(*args):
        r = subprocess.run([*adb, "shell", *args], capture_output=True, timeout=15)
        s = r.stdout.decode("utf-8", "replace")
        if r.returncode or "Permission Denial:" in s:
            errors.append(" ".join(args[:2]))
            return ""
        return s
    t = time.time_ns()//1_000_000
    pid = shell("pidof",PKG).strip()
    pkg = shell("dumpsys","package",PKG)
    win = shell("dumpsys","window","windows")
    power = shell("dumpsys","power")
    policy = shell("dumpsys","window","policy")
    foreground = shell("dumpsys","activity","services",PKG)
    activity = re.search(r"mWakefulness=(\w+)",power)
    guard = re.search(r"\bshowing=(true|false)",policy)
    out = dict(at=t, pid=pid if pid.isdigit() else None,
               versionCode=metric(pkg,r"versionCode=(\d+)"),
               wakefulness=activity[1] if activity else None,
               keyguardShowing=guard[1]=="true" if guard else None,
               bridgeRecord=PKG+"/.Bridge" in foreground, touchRecord=PKG+"/.Touch" in foreground,
               windows=windows(win), errors=errors)
    if verbose:
        out.update(aggregate(shell("dumpsys","meminfo",PKG), shell("dumpsys","gfxinfo",PKG),
                             shell("dumpsys","battery"), shell("dumpsys","cpuinfo")))
    pid_after = shell("pidof",PKG).strip()
    out["sameProcess"] = bool(out["pid"] and pid==pid_after)
    out["sampleMs"] = time.time_ns()//1_000_000-t
    return out


def main():
    a=argparse.ArgumentParser(description=__doc__)
    a.add_argument("--adb", default="adb")
    a.add_argument("--serial", help="registered phone when more than one ADB device is connected")
    a.add_argument("--seconds",type=int,default=0)
    a.add_argument("--interval",type=float,default=3.0)
    a.add_argument("--stats-every",type=int,default=5)
    a.add_argument("--output",type=Path,default=Path("evidence/pet-phone.jsonl"))
    args=a.parse_args()
    if args.seconds<0 or args.interval<1 or args.stats_every<1:
        a.error("Use a nonnegative duration and a positive interval and cadence")
    adb=[args.adb]+(["-s",args.serial] if args.serial else [])
    state=subprocess.run([*adb,"get-state"],timeout=10,capture_output=True)
    if state.returncode or state.stdout.strip()!=b"device":
        a.error("No single authorized phone selected")
    args.output.parent.mkdir(exist_ok=True,parents=True)
    deadline=time.monotonic()+args.seconds
    count=0
    with args.output.open("a",encoding="utf-8") as f:
        while True:
            start=time.monotonic()
            try:
                r=sample(adb,count%args.stats_every==0)
            except subprocess.TimeoutExpired:
                r={"at":time.time_ns()//1_000_000,"errors":["ADB_TIMEOUT"]}
            line=json.dumps(r,ensure_ascii=False)
            print(line,flush=True)
            f.write(line+"\n")
            f.flush()
            count+=1
            if time.monotonic()>=deadline:
                break
            time.sleep(max(0,min(deadline,start+args.interval)-time.monotonic()))


if __name__=="__main__":
    main()
