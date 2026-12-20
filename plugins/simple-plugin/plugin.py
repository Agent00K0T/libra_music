#!/usr/bin/env python3
"""Минимальный пример серверного плагина Libra Music (JSON-RPC 2.0 по stdin/stdout)."""

import json
import sys


def main() -> None:
    line = sys.stdin.readline()
    if not line:
        return
    req = json.loads(line)
    req_id = req.get("id")
    method = req.get("method")

    if method == "ping":
        resp = {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {"ok": True, "message": "Привет от simple-plugin!"},
        }
    else:
        resp = {
            "jsonrpc": "2.0",
            "id": req_id,
            "error": {"code": -32601, "message": f"Неизвестный метод: {method}"},
        }

    sys.stdout.write(json.dumps(resp, ensure_ascii=False) + "\n")
    sys.stdout.flush()


if __name__ == "__main__":
    main()
