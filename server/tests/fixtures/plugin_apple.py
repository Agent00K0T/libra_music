import json
import os
from pathlib import Path
import shutil
import sys
import urllib.request

request = json.loads(sys.stdin.readline())
if request["method"] == "apple.page":
    settings = Path("config.json")
    if settings.exists():
        base = json.loads(settings.read_text())["base"]
        result = {"image": "", "photo": base + "/image", "logo": "",
                  "videos": {"motionSquare": base + "/video.mp4"}}
    else:
        result = {"image": "", "photo": "", "logo": "", "videos": {}}
elif request["method"] == "apple.image":
    with urllib.request.urlopen(request["params"]["input"]["url"], timeout=10) as response:
        data = response.read()
    Path(os.environ["LIBRA_PLUGIN_WORK_DIR"], "artifact.png").write_bytes(data)
    result = {"file": "artifact.png", "mime": "image/png"}
elif request["method"] == "apple.video":
    shutil.copyfile("clip.mp4", Path(os.environ["LIBRA_PLUGIN_WORK_DIR"], "artifact.mp4"))
    result = {"file": "artifact.mp4", "mime": "video/mp4"}
else:
    result = [{"artist": "От плагина", "url": "https://music.apple.com/artist/example"}]
print(json.dumps({"jsonrpc": "2.0", "id": request["id"], "result": result}))
