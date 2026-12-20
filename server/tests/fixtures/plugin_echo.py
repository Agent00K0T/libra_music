import json
import os
import sys

request = json.loads(sys.stdin.readline())
result = {"method": request["method"], "input": request["params"]["input"],
          "user": request["params"]["user"], "secret_visible": "LIBRA_PASSWORD" in os.environ}
print(json.dumps({"jsonrpc": "2.0", "id": request["id"], "result": result}))
