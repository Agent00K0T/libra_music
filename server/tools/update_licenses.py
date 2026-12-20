#!/usr/bin/env python3
"""Создать ведомость лицензий по Cargo.lock и метаданным Cargo."""
import json
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parent.parent
metadata = json.loads(subprocess.check_output(
    ["cargo", "metadata", "--locked", "--format-version", "1"], cwd=root, text=True
))
packages = sorted((p for p in metadata["packages"] if p["name"] != "libra-server"),
                  key=lambda p: (p["name"].lower(), p["version"]))
lines = ["# Зависимости Rust-сервера", "",
         "Ведомость создана из Cargo.lock и метаданных пакетов командой `python3 tools/update_licenses.py`.",
         "Включены зависимости для всех платформ и тестов; не все входят в конкретную сборку.",
         "Указания лицензий взяты из метаданных авторов, а не являются полной проверкой содержимого.",
         "Перед распространением бинарного файла необходимо проверить условия, тексты и уведомления,",
         "вложенный код, стандартную библиотеку Rust и состав конкретной сборки.", "",
         "| Пакет | Версия | Лицензия по метаданным | Источник |", "|---|---|---|---|"]
for p in packages:
    url = p.get("repository") or p.get("homepage") or f'https://crates.io/crates/{p["name"]}/{p["version"]}'
    license_name = p.get("license") or "ТРЕБУЕТ ПРОВЕРКИ: " + str(p.get("license_file") or "не указана")
    lines.append(f'| {p["name"]} | {p["version"]} | {license_name} | [источник]({url}) |')
(root / "THIRD_PARTY_LICENSES.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
