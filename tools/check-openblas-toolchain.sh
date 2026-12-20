#!/usr/bin/env bash
# Проверяет вероятную среду сборки OpenBLAS; сама по себе не доказывает её использование.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
engine=${CONTAINER_ENGINE:-podman}
image='quay.io/pypa/manylinux_2_28_x86_64@sha256:d3f051574f040b4c1d23b18fd06741cd7288c6f537faa0a76b1c7edf048bfa62'
source="$project/dist/packages-test/server-source-cache/gcc-toolset-14-14.2.1-11.el8_10.src.rpm"
printf '%s  %s\n' 0131355464ff7b4958d0d668b3166e05c95c9d0bc4af243ff580a10b78b123eb "$source" | sha256sum -c --status || { echo 'Не найден проверенный исходный RPM GCC.' >&2; exit 1; }
glibc_source="$project/dist/packages-test/server-source-cache/glibc-2.28-251.el8_10.37.src.rpm"
printf '%s  %s\n' 1df11acee4634243788a4da2a5999675b2ddf0a8480b26f7d0e1a35ce9e14c63 "$glibc_source" | sha256sum -c --status || { echo 'Не найден проверенный исходный RPM glibc.' >&2; exit 1; }
"$engine" image exists "$image" || { echo "Нет проверенного образа сборки: $image" >&2; exit 1; }
"$engine" run --rm --pull=never --entrypoint bash "$image" -c '
set -euo pipefail
p=$(gfortran -print-file-name=libgfortran.a)
[[ $(rpm -qf "$p") == gcc-toolset-14-gcc-gfortran-14.2.1-11.el8_10.x86_64 ]]
[[ $(rpm -qf --qf "%{SOURCERPM}" "$p") == gcc-toolset-14-gcc-14.2.1-11.el8_10.src.rpm ]]
printf "%s  %s\n" ce6138b085fb5b88a97addd9b0352135c465b77f6feff554d13c7622ed6228ae "$p" | sha256sum -c --status
glibc=$(gcc -print-file-name=libc_nonshared.a)
[[ $(rpm -qf "$glibc") == glibc-devel-2.28-251.el8_10.37.x86_64 ]]
[[ $(rpm -qf --qf "%{SOURCERPM}" "$glibc") == glibc-2.28-251.el8_10.37.src.rpm ]]
printf "%s  %s\n" 31053d55441a7b4db67084646c360f896468359597b7db09fb1e91f3807fcb3b "$glibc" | sha256sum -c --status
gfortran --version | head -1
'
echo 'GCC и исходный RPM соответствуют проверенной вероятной среде сборки.'
wheel="$project/dist/packages-test/server-source-cache/numpy-2.5.5-cp313-manylinux-x86_64.whl"
printf '%s  %s\n' 824025655df929268bfe6b47ed91a00d14209a6f760847cf150be446829e1ce4 "$wheel" | sha256sum -c --status || { echo 'Не найден проверенный wheel NumPy.' >&2; exit 1; }
work="$project/dist/openblas-toolchain-check"
mkdir -p "$work"
"$engine" run --rm --pull=never --entrypoint cat "$image" /opt/rh/gcc-toolset-14/root/usr/lib/gcc/x86_64-redhat-linux/14/libgfortran.a > "$work/libgfortran.a"
"$engine" run --rm --pull=never --entrypoint cat "$image" /usr/lib64/libc_nonshared.a > "$work/libc_nonshared.a"
ar p "$work/libc_nonshared.a" pthread_atfork.oS > "$work/pthread_atfork.o"
objcopy --dump-section ".text=$work/pthread_atfork.bin" "$work/pthread_atfork.o"
for type in r4 r8; do
  ar p "$work/libgfortran.a" "pow_${type}_i8.o" > "$work/pow_${type}_i8.o"
  objcopy --dump-section ".text._gfortran_pow_${type}_i8=$work/pow_${type}_i8.bin" "$work/pow_${type}_i8.o"
done
tar -xOf "$project/dist/packages-test/libra-core-extra-sources-test.tar" ./openblas-libs-596ed7c.tar.gz > "$work/openblas-libs.tar.gz"
tar -xOzf "$work/openblas-libs.tar.gz" openblas-libs-596ed7c/tools/gfortran_compat.c > "$work/gfortran_compat.c"
printf '%s  %s\n' 27ccc31af371116453c0f69a540847225a68ffc318a83a619b7406fa29f2f4a8 "$work/gfortran_compat.c" | sha256sum -c --status || { echo 'Изменился исходник gfortran_compat.c.' >&2; exit 1; }
"$engine" run --rm --pull=never --entrypoint gcc -v "$work:/scratch" "$image" -O2 -fPIC -fvisibility=hidden -c /scratch/gfortran_compat.c -o /scratch/gfortran_compat.o
objcopy --dump-section ".text=$work/gfortran_compat.bin" "$work/gfortran_compat.o"
python3 - "$wheel" "$work" <<'PY'
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile
import sys

wheel, work = Path(sys.argv[1]), Path(sys.argv[2])
with ZipFile(wheel) as archive:
    name = 'numpy.libs/libscipy_openblas64_-4b78795a.so'
    binary = archive.read(name)
if sha256(binary).hexdigest() != 'ad494a874a8241624183202c0313c67605d648c3b3d6807d899bd6b350347472':
    sys.exit('Изменился проверенный бинарник OpenBLAS.')
# Для этого закреплённого ELF адреса функций совпадают со смещениями в файле.
for kind, offset, relocations in (('r4', 0x13bc300, (0xb, 0x18, 0x22)), ('r8', 0x13bc370, (0xc, 0x19, 0x23))):
    original = bytearray((work / f'pow_{kind}_i8.bin').read_bytes())
    embedded = bytearray(binary[offset:offset + len(original)])
    if len(original) != 108 or len(embedded) != len(original):
        sys.exit(f'Изменилась длина функции {kind}.')
    for pos in relocations:
        original[pos:pos + 4] = embedded[pos:pos + 4] = b'\0' * 4
    if original != embedded:
        sys.exit(f'Код функции {kind} не совпадает с libgfortran.')
print('Две функции libgfortran совпали с OpenBLAS после исключения адресов связывания.')
original = bytearray((work / 'gfortran_compat.bin').read_bytes())
embedded = bytearray(binary[0x13bc280:0x13bc280 + len(original)])
if len(original) != 125 or len(embedded) != len(original):
    sys.exit('Изменилась длина функции concat.')
for pos in (0x24, 0x42, 0x79):
    original[pos:pos + 4] = embedded[pos:pos + 4] = b'\0' * 4
if original != embedded:
    sys.exit('Код concat не совпадает с пересобранным gfortran_compat.c.')
print('Третья функция совпала с пересобранным исходником gfortran_compat.c.')
original = bytearray((work / 'pthread_atfork.bin').read_bytes())
embedded = bytearray(binary[0x13bc3e0:0x13bc3e0 + len(original)])
if len(original) != 16 or len(embedded) != len(original):
    sys.exit('Изменилась длина функции pthread_atfork.')
for pos in (7, 12):
    original[pos:pos + 4] = embedded[pos:pos + 4] = b'\0' * 4
if original != embedded:
    sys.exit('Код pthread_atfork не совпадает с объектом glibc.')
print('Объект pthread_atfork совпал с glibc после исключения адресов связывания.')
PY
echo 'Само использование этого образа и соответствие всех статических объектов ещё не доказаны.'
