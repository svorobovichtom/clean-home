#!/usr/bin/env python3
"""Real titles and artwork for the prototype's Continue and New releases rows, from TMDB.

    python3 -I clean-home/prototype/tools/fetch_posters.py

Writes prototype/posters/: images plus posters.js (titles in English and Russian, image paths). The
folder is in .gitignore: the artwork belongs to its owners and is fetched by whoever runs the script.

The TMDB key is never written anywhere. It is read, in this order, from:
  1. the TMDB_TOKEN environment variable,
  2. the macOS Keychain item "tmdb-token" (add it once with
       security add-generic-password -a "$USER" -s tmdb-token -w
     which asks for the value without echoing it).
Either an API Read Access Token (v4, sent as a Bearer header) or a v3 API key works.

This product uses the TMDB API but is not endorsed or certified by TMDB.
"""
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "posters"
API = "https://api.themoviedb.org/3/"
IMG = "https://image.tmdb.org/t/p/"
CONT_TYPES = ["tv", "tv", "movie", "tv", "tv"]   # matches the five Continue cards in index.html
NEW_COUNT = 12


def token():
    t = os.environ.get("TMDB_TOKEN", "").strip()
    if t:
        return t
    try:
        r = subprocess.run(["security", "find-generic-password", "-s", "tmdb-token", "-w"],
                           capture_output=True, text=True, check=False)
        t = r.stdout.strip()
    except FileNotFoundError:
        t = ""
    if not t:
        sys.exit("No TMDB key: set TMDB_TOKEN, or add the Keychain item:\n"
                 "  security add-generic-password -a \"$USER\" -s tmdb-token -w")
    return t


TOKEN = token()
BEARER = TOKEN.startswith("eyJ")   # v4 read access tokens are JWTs
if BEARER and TOKEN.count(".") != 2:
    # The Keychain's interactive prompt keeps only 128 characters; a v4 token is about 240.
    sys.exit("The TMDB token looks cut short (a v4 token has three dot-separated parts). The interactive\n"
             "Keychain prompt stops at 128 characters; store it this way instead:\n"
             "  read -s T && security add-generic-password -U -a \"$USER\" -s tmdb-token -w \"$T\"; unset T")


def get(path, **params):
    headers = {"Accept": "application/json", "User-Agent": "clean-home-prototype"}
    if BEARER:
        headers["Authorization"] = "Bearer " + TOKEN
    else:
        params["api_key"] = TOKEN
    url = API + path + "?" + urllib.parse.urlencode(params)
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=20) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        # The URL may hold a v3 key: report the path only.
        sys.exit(f"TMDB answered {e.code} for {path}")


def download(size, file_path, name):
    req = urllib.request.Request(IMG + size + file_path, headers={"User-Agent": "clean-home-prototype"})
    with urllib.request.urlopen(req, timeout=30) as r:
        (OUT / name).write_bytes(r.read())
    return "posters/" + name


def title(kind, item_id):
    names = {}
    for lang, code in (("en", "en-US"), ("ru", "ru-RU")):
        d = get(f"{kind}/{item_id}", language=code)
        names[lang] = d.get("name") or d.get("title") or ""
    # No Russian title: TMDB gives the original one (Japanese, Korean…). Better the English one then.
    ru = names.get("ru", "")
    if not ru or (not any("а" <= c.lower() <= "я" or c in "ёЁ" for c in ru) and not ru.isascii()):
        names["ru"] = names["en"]
    return names


def trending(kind):
    items = []
    for page in (1, 2):
        items += get(f"trending/{kind}/week", language="en-US", page=page).get("results", [])
    return [i for i in items if not i.get("adult") and i.get("poster_path") and i.get("backdrop_path")]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("*"):
        old.unlink()
    pool = {"tv": trending("tv"), "movie": trending("movie")}
    used = set()

    def take(kind):
        for i in pool[kind]:
            if (kind, i["id"]) not in used:
                used.add((kind, i["id"]))
                return i
        sys.exit(f"Not enough trending {kind} titles")

    cont = []
    for n, kind in enumerate(CONT_TYPES):
        i = take(kind)
        cont.append({"type": kind, "title": title(kind, i["id"]),
                     "img": download("w780", i["backdrop_path"], f"c{n}.jpg")})
    new = []
    for n in range(NEW_COUNT):
        kind = "movie" if n % 2 == 0 else "tv"
        i = take(kind)
        new.append({"type": kind, "title": title(kind, i["id"]),
                    "img": download("w342", i["poster_path"], f"n{n}.jpg")})

    data = {"source": "TMDB (themoviedb.org). This product uses the TMDB API but is not endorsed or certified by TMDB.",
            "cont": cont, "new": new}
    js = "window.POSTERS=" + json.dumps(data, ensure_ascii=False, indent=1) + ";\n"
    if TOKEN in js:
        sys.exit("Refusing to write: the key ended up in the output")
    (OUT / "posters.js").write_text(js, encoding="utf-8")
    print(f"{len(cont)} Continue and {len(new)} New release cards written to {OUT}")


if __name__ == "__main__":
    main()
