"""Минимальный серверный компонент плагина Libra; журнал — только stderr."""
import json
import sys

try:
    request = json.loads(sys.stdin.readline())
    if request.get("jsonrpc") != "2.0" or request.get("method") != "echo":
        raise ValueError("неизвестный метод")
    result = {"message": request["params"]["input"], "username": request["params"]["user"]}
    response = {"jsonrpc": "2.0", "id": request["id"], "result": result}
except (KeyError, ValueError, TypeError) as error:
    response = {"jsonrpc": "2.0", "id": request.get("id") if "request" in locals() else None,
                "error": {"code": -32602, "message": str(error)}}
print(json.dumps(response, ensure_ascii=False))
