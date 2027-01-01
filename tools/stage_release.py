"""Stage exactly the signed Android outputs for the existing Worker on Linux."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
TOOLS = Path(os.environ["ANDROID_HOME"])/"build-tools"/"36.0.0"
CERT = os.environ["BRIDGE_CERT_SHA256"].lower().replace(":", "")
if not re.fullmatch(r"[a-f0-9]{64}", CERT):
    raise ValueError("Provide your own signing certificate SHA-256 digest via BRIDGE_CERT_SHA256")
PART = 20*1024*1024
DIST = ROOT/"dist"
PUBLIC = ROOT/"relay"/"public"


def stage(module, name, package):
    path = ROOT/"android"/module/"build"/"outputs"/"apk"/"release"/f"{module}-release.apk"
    verification = subprocess.check_output([TOOLS/"apksigner","verify","--print-certs",path],text=True)
    signers = re.findall(r"certificate SHA-256 digest: (\w+)",verification)
    if signers != [CERT]:
        raise RuntimeError(f"{name} certificate mismatch")
    manifest = subprocess.check_output([TOOLS/"aapt2","dump","badging",path],text=True).splitlines()[0]
    if not manifest.startswith(f"package: name='{package}'"):
        raise RuntimeError(manifest)
    if module=="app":
        origin = os.environ["BRIDGE_DEFAULT_ORIGIN"].encode()
        with zipfile.ZipFile(path) as apk:
            dex=b"".join(apk.read(n) for n in apk.namelist() if n.endswith(".dex"))
            pin=(ROOT/".private"/"controller.pin").read_text().splitlines()
            if not origin or origin not in dex or len(pin)!=2 or not all(x.encode() in dex for x in pin):
                raise RuntimeError("Missing relay URL or device binding in APK")
            session=json.loads((ROOT/".private"/"controller.session").read_text())
            secret=session["token"].encode()
            if session["origin"].encode()!=origin or hashlib.sha256(secret).hexdigest()!=pin[0]:
                raise RuntimeError("Controller verifier mismatch")
            if any(secret in apk.read(n) for n in apk.namelist()):
                raise RuntimeError("Controller secret must never ship")
    print(manifest, "certificate", CERT)
    target=DIST/name
    shutil.copyfile(path,target)
    for part in PUBLIC.glob(name+".part*"):
        if re.fullmatch(r"(bridge|practice)\.apk\.part[0-9]+",part.name):
            part.unlink()
    count = 0
    if path.stat().st_size<=PART:
        shutil.copyfile(path,PUBLIC/name)
    else:
        (PUBLIC/name).unlink(missing_ok=True)
        with path.open("rb") as f:
            while data:=f.read(PART):
                (PUBLIC/f"{name}.part{count}").write_bytes(data)
                count+=1
    catalog={"parts":count,"bytes":path.stat().st_size}
    (PUBLIC/(name+".index")).write_text(json.dumps(catalog))
    digest=hashlib.sha256(target.read_bytes()).hexdigest()
    parts=([PUBLIC/f"{name}.part{i}" for i in range(count)] if count else [PUBLIC/name])
    check=hashlib.sha256()
    for part in parts:
        check.update(part.read_bytes())
    if digest!=check.hexdigest():
        raise RuntimeError("Staged APK does not match signed APK")
    return f"{digest}  {name}\n"


if __name__=="__main__":
    DIST.mkdir(exist_ok=True)
    sums=stage("app","bridge.apk","cn.dafeilong.bridge")+stage("practice","practice.apk","cn.dafeilong.practice")
    for folder in (DIST,PUBLIC):
        (folder/"SHA256SUMS").write_text(sums)
    print(sums,end="")
