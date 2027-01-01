"""Provision one private Dot controller and non-secret release verifiers."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import secrets


def digest(text):
    return sha256(text.encode("utf8")).hexdigest()


def prepare(vault, origin, device):
    if not re.fullmatch(r"https://[a-z0-9.-]+", origin) or not re.fullmatch(r"DF1-[a-f0-9]{64}",device):
        raise ValueError("Check enrolled phone fingerprint and relay origin")
    vault.mkdir(mode=0o700,parents=True,exist_ok=True)
    secret=vault/"controller.session"
    pin=vault/"controller.pin"
    if not secret.exists():
        if pin.exists():
            raise ValueError("Restore the existing private controller first")
        with os.fdopen(os.open(secret,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600),"w") as stream:
            json.dump(dict(origin=origin,device="personal",token=secrets.token_hex(32)), stream)
    saved=json.loads(secret.read_text("utf8"))
    if saved["origin"]!=origin or saved["device"]!="personal" or not re.fullmatch(r"[0-9a-f]{64}",saved["token"]):
        raise ValueError("Controller belongs to a different relay or room")
    controller=digest(saved["token"])
    binding=digest(origin+"\n"+device+"\n"+controller)
    expected=controller+"\n"+binding+"\n"
    if pin.exists() and pin.read_text("utf8")!=expected:
        raise ValueError("Device or controller differs from the existing binding")
    if not pin.exists():
        with pin.open("x",encoding="utf8") as stream:
            stream.write(expected)


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("vault",type=Path)
    folder=parser.parse_args().vault
    prepare(folder,(folder/"url.txt").read_text().strip(),(folder/"bound-device.txt").read_text().strip())
