#!/usr/bin/env python3
"""Эталонные ответы: записать с Python-сервера, потом сверять с Rust-сервером.

    # 1. записать ответы работающего старого сервера
    python tools/golden.py record  --base http://127.0.0.1:4535 --cases tools/golden_cases.json --out golden
    # 2. сверить с новым
    python tools/golden.py compare --base http://127.0.0.1:4534 --cases tools/golden_cases.json --golden golden
    # или сравнить два живых сервера напрямую
    python tools/golden.py diff --a http://127.0.0.1:4535 --b http://127.0.0.1:4534 --cases tools/golden_cases.json

Файл случаев — JSON-массив:
    {"name": "login", "method": "POST", "path": "/api/auth/login",
     "json": {"username": "{{env:LIBRA_USER}}", "password": "{{env:LIBRA_PASSWORD}}"},
     "capture": {"token": "token"}}
    {"name": "me", "path": "/api/auth/me", "headers": {"Authorization": "Bearer {{token}}"}}
Подстановки: {{env:ИМЯ}} — переменная окружения, {{имя}} — значение, захваченное ранее через "capture"
(путь через точку в JSON-ответе). Поле "ignore": [ключи] — ещё ключи, значения которых не сравниваются.
Случаи с "mutating": true (меняют данные) пропускаются без флага --mutating.
Только стандартная библиотека. Код выхода 1, если есть расхождения.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

# значения этих ключей меняются от запуска к запуску (токены, соль, время)
DEFAULT_IGNORE = {"token", "expires_at", "created_at", "updated_at", "s", "t"}
VAR = re.compile(r"\{\{\s*([\w.:]+)\s*\}\}")


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **kw):  # редиректы сравниваем как есть, а не следуем за ними
        return None


OPENER = urllib.request.build_opener(_NoRedirect)


def subst(value: Any, ctx: dict[str, Any]) -> Any:
    if isinstance(value, str):
        def rep(m: re.Match) -> str:
            key = m.group(1)
            if key.startswith("env:"):
                v = os.environ.get(key[4:])
                if v is None:
                    raise SystemExit(f"не задана переменная окружения {key[4:]}")
                return v
            if key not in ctx:
                raise SystemExit(f"в подстановке {{{{{key}}}}} нет значения: случай с capture не сработал?")
            return str(ctx[key])
        return VAR.sub(rep, value)
    if isinstance(value, list):
        return [subst(v, ctx) for v in value]
    if isinstance(value, dict):
        return {k: subst(v, ctx) for k, v in value.items()}
    return value


def dig(obj: Any, path: str) -> Any:
    for part in path.split("."):
        if isinstance(obj, dict) and part in obj:
            obj = obj[part]
        elif isinstance(obj, list) and part.isdigit() and int(part) < len(obj):
            obj = obj[int(part)]
        else:
            return None
    return obj


def run_case(base: str, case: dict, ctx: dict[str, Any]) -> dict:
    headers = {k: subst(v, ctx) for k, v in case.get("headers", {}).items()}
    data = None
    if "json" in case:
        data = json.dumps(subst(case["json"], ctx), ensure_ascii=False).encode()
        headers.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(base.rstrip("/") + subst(case["path"], ctx), data=data,
                                 method=case.get("method", "GET"), headers=headers)
    try:
        with OPENER.open(req, timeout=60) as r:
            status, hdrs, raw = r.status, r.headers, r.read()
    except urllib.error.HTTPError as e:
        status, hdrs, raw = e.code, e.headers, e.read()
    ctype = (hdrs.get("Content-Type") or "").split(";")[0].strip()
    result: dict[str, Any] = {"status": status, "content_type": ctype}
    if ctype == "application/json" or ctype.endswith("+json"):
        try:
            result["json"] = json.loads(raw)
        except ValueError:
            result["text"] = raw.decode("utf-8", "replace")
    elif ctype.startswith("text/"):
        result["text"] = raw.decode("utf-8", "replace")
    elif raw:
        result["binary"] = {"sha256": hashlib.sha256(raw).hexdigest(), "size": len(raw)}
    for var, expr in case.get("capture", {}).items():
        ctx[var] = dig(result.get("json"), expr)
    return result


def strip(value: Any, ignore: set[str]) -> Any:
    if isinstance(value, dict):
        return {k: "<ignored>" if k in ignore else strip(v, ignore) for k, v in value.items()}
    if isinstance(value, list):
        return [strip(v, ignore) for v in value]
    return value


def _num(x: Any) -> bool:
    return isinstance(x, (int, float)) and not isinstance(x, bool)


def diff(a: Any, b: Any, path: str = "$") -> list[str]:
    """Различия между эталоном `a` и новым ответом `b`; пустой список — совпадают."""
    if _num(a) and _num(b):
        return [] if a == b else [f"{path}: {a!r} != {b!r}"]
    if type(a) is not type(b):
        return [f"{path}: тип {type(a).__name__} != {type(b).__name__}"]
    if isinstance(a, dict):
        out: list[str] = []
        for k in sorted(set(a) | set(b)):
            if k not in a:
                out.append(f"{path}.{k}: нет в эталоне")
            elif k not in b:
                out.append(f"{path}.{k}: нет в новом ответе")
            else:
                out += diff(a[k], b[k], f"{path}.{k}")
        return out
    if isinstance(a, list):
        if len(a) != len(b):
            return [f"{path}: длина {len(a)} != {len(b)}"]
        out = []
        for i, (x, y) in enumerate(zip(a, b)):
            out += diff(x, y, f"{path}[{i}]")
        return out
    return [] if a == b else [f"{path}: {a!r} != {b!r}"]


def load_cases(path: str, mutating: bool) -> list[dict]:
    cases = json.loads(Path(path).read_text(encoding="utf-8"))
    names = [c["name"] for c in cases]
    if len(names) != len(set(names)):
        raise SystemExit("имена случаев должны быть уникальны")
    return [c for c in cases if mutating or not c.get("mutating")]


def run_all(base: str, cases: list[dict]) -> dict[str, dict]:
    ctx: dict[str, Any] = {}
    return {c["name"]: run_case(base, c, ctx) for c in cases}


def report(cases: list[dict], expected: dict[str, dict], actual: dict[str, dict]) -> int:
    bad = 0
    for c in cases:
        ignore = DEFAULT_IGNORE | set(c.get("ignore", []))
        problems = diff(strip(expected[c["name"]], ignore), strip(actual[c["name"]], ignore))
        if problems:
            bad += 1
            print(f"✗ {c['name']}")
            for p in problems[:10]:
                print(f"    {p}")
            if len(problems) > 10:
                print(f"    … ещё {len(problems) - 10}")
        else:
            print(f"✓ {c['name']}")
    print(f"\nрасхождений: {bad} из {len(cases)}")
    return 1 if bad else 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("record", "compare", "diff"):
        p = sub.add_parser(name)
        p.add_argument("--cases", required=True)
        p.add_argument("--mutating", action="store_true", help="выполнять и случаи, меняющие данные")
    sub.choices["record"].add_argument("--base", required=True)
    sub.choices["record"].add_argument("--out", default="golden")
    sub.choices["compare"].add_argument("--base", required=True)
    sub.choices["compare"].add_argument("--golden", default="golden")
    sub.choices["diff"].add_argument("--a", required=True, help="эталонный (старый) сервер")
    sub.choices["diff"].add_argument("--b", required=True, help="проверяемый (новый) сервер")
    args = ap.parse_args()

    cases = load_cases(args.cases, args.mutating)
    if args.cmd == "record":
        out = Path(args.out)
        out.mkdir(parents=True, exist_ok=True)
        for name, res in run_all(args.base, cases).items():
            (out / f"{name}.json").write_text(json.dumps(res, ensure_ascii=False, indent=2, sort_keys=True),
                                              encoding="utf-8")
            print(f"записан {name}: {res['status']}")
        return 0
    if args.cmd == "compare":
        gdir = Path(args.golden)
        expected = {c["name"]: json.loads((gdir / f"{c['name']}.json").read_text(encoding="utf-8")) for c in cases}
        return report(cases, expected, run_all(args.base, cases))
    return report(cases, run_all(args.a, cases), run_all(args.b, cases))


if __name__ == "__main__":
    sys.exit(main())
