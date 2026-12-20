"""Локальный стенд: один адрес, как nginx на сервере.

  /rest/*  → Navidrome (по умолчанию 127.0.0.1:4533)
  /api/*   → libra-core (127.0.0.1:4534)
  /*       → статика веб-версии

Запуск: server/.venv/bin/python -I tools/devserver.py --web <папка веба> [--port 8090]
"""
from __future__ import annotations

import argparse
from pathlib import Path

import httpx
import uvicorn
from starlette.applications import Starlette
from starlette.background import BackgroundTask
from starlette.requests import Request
from starlette.responses import FileResponse, Response, StreamingResponse
from starlette.routing import Route

HOP = {"connection", "keep-alive", "transfer-encoding", "te", "upgrade", "proxy-authorization", "host", "content-length"}


def make_app(web: Path, nd: str, core: str) -> Starlette:
    client = httpx.AsyncClient(timeout=None)

    async def proxy(request: Request) -> Response:
        path = request.url.path
        base = nd if path.startswith("/rest/") else core
        url = httpx.URL(base + path, query=request.url.query.encode())
        headers = {k: v for k, v in request.headers.items() if k.lower() not in HOP}
        req = client.build_request(request.method, url, headers=headers, content=request.stream())
        resp = await client.send(req, stream=True)
        # тело отдаём как есть (возможно, сжатое) — заголовок content-encoding оставляем
        out = {k: v for k, v in resp.headers.items() if k.lower() not in HOP}
        return StreamingResponse(resp.aiter_raw(), status_code=resp.status_code, headers=out,
                                 background=BackgroundTask(resp.aclose))

    async def static(request: Request) -> Response:
        rel = request.path_params.get("path", "") or "index.html"
        f = (web / rel).resolve()
        if not str(f).startswith(str(web.resolve())) or not f.is_file():
            f = web / "index.html"
        media = "application/wasm" if f.suffix == ".wasm" else None
        return FileResponse(f, media_type=media, headers={"Cache-Control": "no-cache"})

    methods = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD"]
    return Starlette(routes=[
        Route("/rest/{rest:path}", proxy, methods=methods),
        Route("/api/{rest:path}", proxy, methods=methods),
        Route("/{path:path}", static),
    ])


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--web", type=Path, required=True)
    ap.add_argument("--port", type=int, default=8090)
    ap.add_argument("--navidrome", default="http://127.0.0.1:4533")
    ap.add_argument("--core", default="http://127.0.0.1:4534")
    a = ap.parse_args()
    uvicorn.run(make_app(a.web, a.navidrome, a.core), host="127.0.0.1", port=a.port, log_level="warning")


if __name__ == "__main__":
    main()
