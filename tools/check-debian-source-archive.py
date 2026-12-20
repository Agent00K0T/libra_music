#!/usr/bin/env python3
"""Сверяет архив исходников Debian с составом образа, не извлекая файлы."""

import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile


def verify(stream, expected_packages):
    hashes = {}
    sizes = {}
    metadata = {}
    required = {"./SHA256SUMS", "./packages.txt", "./missing.txt"}
    with tarfile.open(fileobj=stream, mode="r|") as archive:
        for member in archive:
            if member.isdir():
                continue
            if not member.isfile() or member.name in hashes:
                raise ValueError(f"Неожиданный или повторяющийся элемент: {member.name}")
            digest = hashlib.sha256()
            content = bytearray() if member.name in required or member.name.endswith(".dsc") else None
            with archive.extractfile(member) as source:
                while chunk := source.read(1024 * 1024):
                    digest.update(chunk)
                    if content is not None:
                        content.extend(chunk)
            hashes[member.name] = digest.hexdigest()
            sizes[member.name] = member.size
            if content is not None:
                metadata[member.name] = bytes(content)
    if not required.issubset(metadata):
        raise ValueError("В архиве отсутствуют список пакетов, список ошибок или контрольные суммы")
    if metadata["./missing.txt"]:
        raise ValueError("В архиве указан неполученный исходный пакет")
    packages = metadata["./packages.txt"].decode().splitlines()
    if not packages or len(packages) != len(set(packages)) or set(packages) != set(expected_packages):
        raise ValueError("Список исходных пакетов не совпадает с текущим образом")
    expected_hashes = {}
    for line in metadata["./SHA256SUMS"].decode().splitlines():
        digest, name = line.split("  ", 1)
        if name in expected_hashes:
            raise ValueError(f"Повтор в списке контрольных сумм: {name}")
        expected_hashes[name] = digest
    if "./packages.txt" not in expected_hashes or "./missing.txt" not in expected_hashes:
        raise ValueError("Списки пакетов отсутствуют в контрольных суммах")
    hashes.pop("./SHA256SUMS")
    if hashes != expected_hashes:
        raise ValueError("Состав архива или контрольные суммы файлов не совпадают")
    descriptors = {}
    described_files = 0
    for name, data in metadata.items():
        if not name.endswith(".dsc"):
            continue
        text = data.decode()
        source = re.search(r"(?m)^Source:\s*(\S+)\s*$", text)
        version = re.search(r"(?m)^Version:\s*(\S+)\s*$", text)
        checksum_block = re.search(r"(?m)^Checksums-Sha256:\s*\n((?:[ \t]+[^\n]+\n)+)", text)
        if not source or not version or not checksum_block:
            raise ValueError(f"Неполное описание исходного пакета: {name}")
        package = f"{source.group(1)}={version.group(1)}"
        if package in descriptors:
            raise ValueError(f"Повторное описание исходного пакета: {package}")
        descriptors[package] = name
        for line in checksum_block.group(1).splitlines():
            digest, size, filename = line.split()
            described_files += 1
            path = "./" + filename
            if "/" in filename or hashes.get(path) != digest or sizes.get(path) != int(size):
                raise ValueError(f"В исходном описании {name} отсутствует или изменён файл {filename}")
    if set(descriptors) != set(packages):
        raise ValueError("Описания исходных пакетов не совпадают со списком образа")
    return len(packages), len(hashes), described_files


def main():
    if len(sys.argv) != 2 or not Path(sys.argv[1]).is_file():
        raise ValueError("Укажите существующий архив исходников Debian")
    engine = os.environ.get("CONTAINER_ENGINE", "podman")
    image = os.environ.get("LIBRA_SERVER_IMAGE", "localhost/libra-core:test")
    packages = subprocess.check_output(
        [engine, "run", "--rm", "--entrypoint", "dpkg-query", image, "-W",
         "-f=${source:Package}=${source:Version}\n"], text=True,
    ).splitlines()
    with subprocess.Popen(["zstd", "-dc", sys.argv[1]], stdout=subprocess.PIPE) as process:
        try:
            count, files, described_files = verify(process.stdout, packages)
        finally:
            process.stdout.close()
        if process.wait() != 0:
            raise ValueError("Не удалось распаковать архив zstd")
    print(f"Исходники Debian: список {count} пакетов совпадает, суммы {files} файлов проверены.")
    print(f"Проверены {count} описаний пакетов и {described_files} ссылок на исходные файлы.")
    print("Проверка состава и сумм не подтверждает полноту условий лицензий или воспроизводимость сборки.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.SubprocessError, tarfile.TarError) as error:
        sys.exit(f"Ошибка проверки исходников Debian: {error}")
