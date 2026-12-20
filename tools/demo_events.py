# Демо-история прослушиваний (только для локального стенда/скриншотов)
import json, random, sys, time, uuid, urllib.request
token = open(sys.argv[1]).read().strip()
q = "u=owner&p=libra-demo&v=1.16.1&c=demo&f=json"
songs = json.load(urllib.request.urlopen(f"http://127.0.0.1:4533/rest/search3?{q}&query=&songCount=500&artistCount=0&albumCount=0"))["subsonic-response"]["searchResult3"]["song"]
random.seed(42)
fav = random.sample(songs, 40)
now = int(time.time() * 1000)
events = []
day = 86400000
for d in range(34, -1, -1):
    if d in (12, 13, 20):  # пара дней без музыки — чтобы серия была реальной
        continue
    for _ in range(random.choice([1, 2, 2, 3])):
        hour = random.choice([8, 9, 13, 18, 19, 20, 21, 22, 23, 0])
        t = now - d * day - (now % day) + hour * 3600000 + random.randint(0, 3000000) - 7 * 3600000
        if t > now - 60000:
            continue
        for _ in range(random.randint(4, 14)):
            s = random.choice(fav if random.random() < 0.7 else songs)
            dur = s.get("duration", 180) * 1000
            frac = 1.0 if random.random() < 0.72 else random.uniform(0.05, 0.45)
            lis = int(dur * frac)
            arts = [a["name"] for a in s.get("artists", [])] or [s.get("artist", "")]
            ids = [a["id"] for a in s.get("artists", [])]
            events.append({"id": str(uuid.uuid4()), "track_id": s["id"], "title": s["title"], "album": s.get("album", ""),
                           "album_id": s.get("albumId", ""), "album_artist": s.get("displayAlbumArtist", ""),
                           "artists": arts, "artist_ids": ids, "duration_ms": dur, "listened_ms": lis,
                           "started_at": t, "ended_at": t + lis, "device": random.choice(["Xiaomi Redmi 15", "Firefox на Linux"]),
                           "source": "demo", "genre": s.get("genre", "")})
            t += lis + random.randint(1000, 20000)
req = urllib.request.Request("http://127.0.0.1:4534/api/events", data=json.dumps(events).encode(), method="POST",
                             headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
print(len(events), urllib.request.urlopen(req).read().decode())
# пара треков — в «Любимое»
ids = "&".join("id=" + s["id"] for s in fav[:25])
urllib.request.urlopen(f"http://127.0.0.1:4533/rest/star?{q}&{ids}").read()
