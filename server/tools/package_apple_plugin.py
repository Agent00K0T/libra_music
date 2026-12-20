#!/usr/bin/env python3
"""Собрать пакет Apple для последующей установки; действующие настройки не меняет."""
import argparse
import json
import shutil
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--debug", action="store_true", help="быстрая отладочная сборка")
args = parser.parse_args()
command = ["cargo", "build", "--locked", "--bin", "libra-apple-plugin"]
if not args.debug:
    command.append("--release")
subprocess.run(command, cwd=root, check=True)
metadata = json.loads(subprocess.check_output(["cargo", "metadata", "--locked", "--no-deps", "--format-version", "1"], cwd=root, text=True))
target = Path(metadata["target_directory"])
out = target / "plugin-packages" / "apple"
out.mkdir(parents=True, exist_ok=True)
shutil.copy2(root / "plugins/apple/plugin.json", out / "plugin.json")
shutil.copy2(target / ("debug" if args.debug else "release") / "libra-apple-plugin", out / "libra-apple-plugin")
print(f"Пакет подготовлен: {out}")
