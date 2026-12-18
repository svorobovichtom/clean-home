#!/usr/bin/env python3
"""JointSpace API of a Philips Android TV (port 1926, HTTPS, digest auth). No third-party packages.

    export TV_IP=192.168.1.50
    clean-home/tools/jointspace.py pair          step 1: the TV shows a PIN on screen
    clean-home/tools/jointspace.py grant 1234    step 2: the PIN from the screen; the key is saved (see AUTH)
    clean-home/tools/jointspace.py adb           prints the adb command that gives the key to the launcher
    clean-home/tools/jointspace.py get ambilight/currentconfiguration
    clean-home/tools/jointspace.py get menuitems/settings/structure > structure.json

The key is kept in ~/.config/clean-home/jointspace-auth.json (mode 600). Never commit or share it.
The protocol is the one in pylips (github.com/eslavnov/pylips) and Home Assistant's philips_js integration.
"""
import base64
import hashlib
import hmac
import json
import os
import secrets
import ssl
import sys
import urllib.request
from pathlib import Path

HOST = os.environ.get("TV_IP") or sys.exit("Set TV_IP to the TV's address, e.g. export TV_IP=192.168.1.50")
BASE = f"https://{HOST}:1926/6/"
AUTH = Path(os.environ.get("JOINTSPACE_AUTH", Path.home() / ".config" / "clean-home" / "jointspace-auth.json"))
# The shared signing key from the Philips apps, already public in pylips and Home Assistant.
SECRET = base64.b64decode("JCqdN5AcnAHgJYseUn7ER5k3qgtemfUvMRghQpTfTZq7Cvv8EPQPqfz6dDxPQPSu4gKFPWkJGw32zyASgJkHwCjU")

CTX = ssl.create_default_context()
CTX.check_hostname = False
CTX.verify_mode = ssl.CERT_NONE          # the TV's certificate is self-signed


def device(dev_id):
    return {"device_name": "tv-launcher", "device_os": "Android", "app_name": "tv-launcher",
            "type": "native", "app_id": "app.id", "id": dev_id}


def call(path, body=None, user=None, password=None, timeout=10):
    handlers = [urllib.request.HTTPSHandler(context=CTX)]
    if user:
        pm = urllib.request.HTTPPasswordMgrWithDefaultRealm()
        pm.add_password(None, BASE, user, password)
        handlers.append(urllib.request.HTTPDigestAuthHandler(pm))
    opener = urllib.request.build_opener(*handlers)
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(BASE + path, data=data, method="POST" if data else "GET",
                                 headers={"Content-Type": "application/json"} if data else {})
    with opener.open(req, timeout=timeout) as r:
        raw = r.read().decode("utf-8", "replace")
    return json.loads(raw) if raw.strip() else {}


def save(d):
    AUTH.parent.mkdir(parents=True, exist_ok=True)
    AUTH.write_text(json.dumps(d, indent=1))
    AUTH.chmod(0o600)


def main(a):
    if not a or a[0] in ("-h", "--help"):
        print(__doc__); return 0
    cmd = a[0]
    if cmd == "pair":
        dev_id = secrets.token_hex(8)
        r = call("pair/request", {"scope": ["read", "write", "control"], "device": device(dev_id)})
        if r.get("error_id") != "SUCCESS":
            print("error:", r); return 1
        save({"user": dev_id, "auth_key": r["auth_key"], "timestamp": r["timestamp"], "paired": False})
        print(f"The TV shows a PIN; enter it with grant within {r.get('timeout', '?')} s")
        return 0
    if cmd == "grant":
        st = json.loads(AUTH.read_text()); pin = a[1]
        sig = base64.b64encode(hmac.new(SECRET, f"{st['timestamp']}{pin}".encode(), hashlib.sha1).hexdigest().encode()).decode()
        dev = device(st["user"]); dev["auth_key"] = st["auth_key"]
        r = call("pair/grant", {"auth": {"auth_AppId": "1", "pin": str(pin), "auth_timestamp": st["timestamp"],
                                         "auth_signature": sig}, "device": dev},
                 user=st["user"], password=st["auth_key"])
        print(r)
        if r.get("error_id", "SUCCESS") == "SUCCESS":
            st["paired"] = True; save(st)
        return 0
    st = json.loads(AUTH.read_text())
    if cmd == "adb":
        # The command that hands the key to the launcher; run it yourself, it is not sent anywhere.
        print(f"adb shell am broadcast -n com.gathin.tvhome/.CleanSecrets --es js_user {st['user']} --es js_key {st['auth_key']}")
        return 0
    if cmd == "get":
        print(json.dumps(call(a[1], user=st["user"], password=st["auth_key"]), ensure_ascii=False, indent=1)); return 0
    if cmd == "post":
        print(json.dumps(call(a[1], json.loads(a[2]), user=st["user"], password=st["auth_key"]), ensure_ascii=False, indent=1)); return 0
    print(__doc__); return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
