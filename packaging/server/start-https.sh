#!/usr/bin/env bash
# Определяет публичный IP или домен и выбирает соответствующий профиль сертификата.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
config=${1:-}
engine=${CONTAINER_ENGINE:-podman}
[[ -f "$config" ]] || { echo "Укажите файл server.env: $0 /путь/server.env" >&2; exit 1; }
count=$(grep -c '^LIBRA_PUBLIC_DOMAIN=' "$config" || true)
value=$(sed -n 's/^LIBRA_PUBLIC_DOMAIN=//p' "$config" | head -n 1 | sed 's/[[:space:]]*$//; s/^"//; s/"$//')
[[ "$count" == 1 && -n "$value" ]] || { echo 'Задайте один публичный домен или IP в LIBRA_PUBLIC_DOMAIN.' >&2; exit 1; }
lower=$(printf '%s' "$value" | tr 'A-Z' 'a-z' | sed 's/\.$//')
choose_ip() { LIBRA_PUBLIC_DOMAIN=$1; LIBRA_CADDYFILE=./Caddyfile.ip; }
choose_domain() { LIBRA_PUBLIC_DOMAIN=$1; LIBRA_CADDYFILE=./Caddyfile; }
if [[ "$lower" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  IFS=. read -r o1 o2 o3 o4 <<< "$lower"
  for octet in "$o1" "$o2" "$o3" "$o4"; do
    [[ "$octet" =~ ^[0-9]+$ && "$octet" -le 255 ]] || { echo 'Некорректный публичный IP.' >&2; exit 1; }
  done
  if [[ "$o1" == 0 || "$o1" == 10 || "$o1" == 127 || "$o1" -ge 224 \
     || ( "$o1" == 172 && "$o2" -ge 16 && "$o2" -le 31 ) \
     || ( "$o1" == 192 && "$o2" == 168 ) \
     || ( "$o1" == 169 && "$o2" == 254 ) \
     || ( "$o1" == 100 && "$o2" -ge 64 && "$o2" -le 127 ) ]]; then
    echo 'Нужен публичный IP; локальные адреса не получают публичный сертификат.' >&2; exit 1
  fi
  choose_ip "$lower"
elif [[ "$lower" == *:* ]]; then
  [[ "$lower" =~ ^[0-9a-f.:]+$ ]] || { echo 'Некорректный публичный IP.' >&2; exit 1; }
  case "$lower" in
    fe80:*|fe8:*|fe9:*|fea:*|feb:*|fc:*|fd:*|::1|::) echo 'Нужен публичный IP; локальные адреса не получают публичный сертификат.' >&2; exit 1 ;;
  esac
  choose_ip "[$lower]"
else
  [[ "$lower" =~ ^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$ ]] \
    || { echo 'Укажите публичный домен без схемы и порта.' >&2; exit 1; }
  case "$lower" in
    *.local|*.localhost|*.internal|*.invalid|*.test|*.onion|*.home.arpa)
      echo 'Укажите публичный домен без схемы и порта.' >&2; exit 1 ;;
  esac
  choose_domain "$lower"
fi
export LIBRA_PUBLIC_DOMAIN LIBRA_CADDYFILE
exec "$engine" compose --env-file "$config" \
  -f "$project/packaging/server/compose.yaml" \
  -f "$project/packaging/server/compose.https.yaml" up -d
