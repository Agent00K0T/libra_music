#!/usr/bin/env bash
# Для проверяемого пробного выпуска используем JDK с исправлением безопасности.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
fail() { echo "Нельзя собрать Flatpak: $*" >&2; exit 1; }
[[ -n ${JAVA_HOME:-} && -r ${JAVA_HOME}/release ]] || fail 'укажите JAVA_HOME для Eclipse Temurin 21.0.13.1+2.'
grep -Fqx 'IMPLEMENTOR="Eclipse Adoptium"' "$JAVA_HOME/release" || fail 'для текущего выпуска нужен Eclipse Temurin.'
grep -Fqx 'FULL_VERSION="21.0.13.1+2-LTS"' "$JAVA_HOME/release" || fail 'для текущего выпуска нужен Temurin 21.0.13.1+2; обновите исходники и проверку при смене версии.'
if [[ ${1:-} == --built ]]; then
    runtime="$project/client/composeApp/build/compose/binaries/main/app/libra-music/lib/runtime"
    [[ -r "$runtime/release" ]] || fail 'приложение для Linux ещё не собрано.'
    grep -Fqx 'JAVA_VERSION="21.0.13.1"' "$runtime/release" || fail 'Java внутри приложения устарела; пересоберите приложение с этой JDK.'
    cmp -s "$JAVA_HOME/lib/server/libjvm.so" "$runtime/lib/server/libjvm.so" || fail 'Java внутри приложения не совпадает с JAVA_HOME.'
    cmp -s "$JAVA_HOME/lib/libjava.so" "$runtime/lib/libjava.so" || fail 'Java внутри приложения не совпадает с JAVA_HOME.'
    python3 - "$JAVA_HOME" "$runtime" <<'PY'
from pathlib import Path
import re, sys
jdk, runtime = map(Path, sys.argv[1:])
match = re.search(r'^MODULES="([^"]+)"$', (runtime / 'release').read_text(), re.M)
if not match:
    sys.exit('Не найден список Java-модулей.')
modules = match.group(1).split()
for module in modules:
    source, packaged = jdk / 'legal' / module, runtime / 'legal' / module
    original = {p.relative_to(source) for p in source.rglob('*') if p.is_file()}
    included = {p.relative_to(packaged) for p in packaged.rglob('*') if p.is_file()}
    if not original or original != included or any((source / p).read_bytes() != (packaged / p).read_bytes() for p in original):
        sys.exit(f'Юридические файлы Java-модуля {module} отличаются от JDK.')
print(f'Уведомления для {len(modules)} Java-модулей совпадают с JDK.')
PY
fi
