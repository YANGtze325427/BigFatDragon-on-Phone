"""Build an allowlisted, reproducible package, excluding credentials and device data."""
from pathlib import Path
from hashlib import sha256
import zipfile

root = Path(__file__).resolve().parents[1]
out = root / "dist" / "Dafeilong-Dot.zip"
assets = ("bridge.apk", "practice.apk", "SHA256SUMS")
members = [
    "cloud/start-lab.sh", "cloud/云电脑验收.md", "cloud/bridge.py", "cloud/accept.py",
    "relay/package.json", "relay/package-lock.json", "relay/worker.mjs",
    "relay/probe.mjs", "relay/public-test.mjs",
    "relay/public/index.html", "relay/public/desk.js",
    "relay/public/practice.js", "relay/public/style.css",
    "docs/MCP-Phone-Use-LICENSE.txt",
]
payload = {}
for name in members:
    payload[name] = (root / name).read_bytes().replace(b"\r\n", b"\n")
for name in assets:
    payload["relay/public/" + name] = (root / "dist" / name).read_bytes()
sums = payload["relay/public/SHA256SUMS"].decode("ascii").splitlines()
for name in assets[:2]:
    if sha256(payload["relay/public/" + name]).hexdigest() + "  " + name not in sums:
        raise ValueError("Missing hash or stale APK: " + name)
with zipfile.ZipFile(out.with_suffix(".zip.part"), "w") as z:
    for name in sorted(payload):
        item = zipfile.ZipInfo("Dafeilong-Dot/" + name, date_time=(2026, 1, 1, 0, 0, 0))
        item.create_system = 3
        item.external_attr = (0o100700 if name.endswith(".sh") else 0o100600) << 16
        z.writestr(item, payload[name], compress_type=zipfile.ZIP_DEFLATED)
out.with_suffix(".zip.part").replace(out)
print(sha256(out.read_bytes()).hexdigest(), out.name)
