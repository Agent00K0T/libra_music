#!/usr/bin/env python3
"""Снимает контракт работающего Python-сервера: contract/openapi.json, routes.txt и чек-лист PORTING.md.

Запуск (из папки libra-rs, в окружении, где стоит libra_core):
    python tools/export_openapi.py --server ../server

Какие маршруты уже перенесены, записывается в contract/ported.txt («МЕТОД путь» по строке);
по нему в PORTING.md расставляются галочки.
"""
from __future__ import annotations

import argparse
import json
import sys
import tempfile
from pathlib import Path

METHODS = ("get", "post", "put", "patch", "delete")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--server", default="../server", help="папка, где лежит пакет libra_core")
    ap.add_argument("--out", default="contract", help="куда писать результат")
    args = ap.parse_args()

    sys.path.insert(0, str(Path(args.server).resolve()))
    from libra_core.app import create_app  # noqa: E402
    from libra_core.config import Settings  # noqa: E402

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp)
        cfg = Settings(library_dir=t / "library", data_dir=t / "core", upload_dir=t / "upload")
        cfg.ensure_dirs()
        spec = create_app(cfg).openapi()

    routes = sorted(
        ((m.upper(), path) for path, item in spec["paths"].items() for m in item if m in METHODS),
        key=lambda r: (r[1], r[0]),
    )
    (out / "openapi.json").write_text(json.dumps(spec, ensure_ascii=False, indent=2), encoding="utf-8")
    (out / "routes.txt").write_text("".join(f"{m} {p}\n" for m, p in routes), encoding="utf-8")

    ported_file = out / "ported.txt"
    ported = set()
    if ported_file.exists():
        ported = {" ".join(line.split()) for line in ported_file.read_text(encoding="utf-8").splitlines()
                  if line.strip() and not line.startswith("#")}
    known = {f"{m} {p}" for m, p in routes}
    unknown = sorted(ported - known)

    lines = [f"# Чек-лист переноса: {sum(1 for m, p in routes if f'{m} {p}' in ported)} из {len(routes)}", ""]
    for m, p in routes:
        mark = "x" if f"{m} {p}" in ported else " "
        lines.append(f"- [{mark}] `{m} {p}`")
    (out / "PORTING.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"маршрутов: {len(routes)}, перенесено: {len(ported & known)}")
    if unknown:
        print("в ported.txt есть строки, которых нет в OpenAPI:", *unknown, sep="\n  ")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
