# Скриншоты веб-версии с демо-стенда (Playwright + Chromium, без экрана)
import json
import sys
import time
import urllib.request
from pathlib import Path

from playwright.sync_api import sync_playwright

BASE = "http://127.0.0.1:8090"
OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
only = set(sys.argv[2:])

req = urllib.request.Request(BASE + "/api/auth/login", data=json.dumps(
    {"username": "owner", "password": "libra-demo", "device": "Chromium (скриншоты)"}).encode(),
    headers={"Content-Type": "application/json"}, method="POST")
login = json.load(urllib.request.urlopen(req))
session = json.dumps({"server": BASE, "token": login["token"], "username": login["username"], "subsonic": login["subsonic"]})

q = "u=owner&p=libra-demo&v=1.16.1&c=shots&f=json"
albums = json.load(urllib.request.urlopen(f"{BASE}/rest/getAlbumList2?{q}&type=alphabeticalByName&size=100"))["subsonic-response"]["albumList2"]["album"]
black = next(a for a in albums if a["name"].startswith("Black Souls"))
genshin = next(a for a in albums if "Jadeite" in a["name"])
artists = json.load(urllib.request.urlopen(f"{BASE}/rest/getArtists?{q}"))["subsonic-response"]["artists"]["index"]
hoyo = next(a for i in artists for a in i["artist"] if a["name"] == "HOYO-MiX")

shots = [
    ("01-albums", "tab/1", 1440, 900, 6),
    ("02-tracks", "tab/0", 1440, 900, 5),
    ("03-album", f"album/{black['id']}", 1440, 900, 6),
    ("04-now-playing", f"play/{genshin['id']}/2", 1440, 900, 8),
    ("05-stats", "stats", 1440, 900, 6),
    ("06-artist", f"artist/{hoyo['id']}", 1440, 900, 7),
    ("07-history", "history", 1440, 900, 5),
    ("08-mobile-albums", "tab/1", 412, 915, 6),
    ("09-mobile-now-playing", f"play/{black['id']}/0", 412, 915, 9),
    ("10-mobile-stats", "stats", 412, 915, 6),
    ("11-settings", "settings", 1440, 900, 4),
]

with sync_playwright() as p:
    b = p.chromium.launch(args=["--autoplay-policy=no-user-gesture-required", "--enable-unsafe-swiftshader"])
    for name, link, w, h, wait in shots:
        if only and name not in only:
            continue
        ctx = b.new_context(viewport={"width": w, "height": h}, device_scale_factor=2 if w < 600 else 1, color_scheme="dark")
        page = ctx.new_page()
        page.on("console", lambda m: m.type == "error" and print("  console:", m.text[:200]))
        page.goto(BASE + "/")
        page.evaluate("([s, s2]) => { localStorage.setItem('libra.session', s); localStorage.setItem('libra.theme_source', s2); }", [session, 'COVER' if 'now-playing' in name else 'WALLPAPER'])
        page.goto(f"{BASE}/#{link}")
        page.wait_for_selector("canvas", timeout=60000)
        time.sleep(wait)
        page.screenshot(path=str(OUT / f"{name}.png"))
        print("ok", name)
        ctx.close()
    b.close()
