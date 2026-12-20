#!/bin/bash
# Цвет обоев ПК → настройки Libra на сервере (веб-версия с темой «Обои» берёт его как зерно Material You).
# Подключение — хук Noctalia colors_changed в ~/.config/noctalia/hooks.toml (событие, без опроса):
#   colors_changed = [ ..., «путь к скрипту» ]
# Нужен токен входа: один раз — curl -X POST $LIBRA_URL/api/auth/login ... > ~/.config/libra/token
set -euo pipefail
LIBRA_URL="${LIBRA_URL:?Укажите адрес сервера в LIBRA_URL}"
TOKEN_FILE="${LIBRA_TOKEN_FILE:-$HOME/.config/libra/token}"
# основной цвет темы Noctalia: GTK-шаблон Noctalia пишет его как accent_color
CSS="${NOCTALIA_GTK_CSS:-$HOME/.config/gtk-4.0/noctalia.css}"

[[ -r "$TOKEN_FILE" && -r "$CSS" ]] || exit 0
seed="$(grep -m1 -oP '@define-color accent_color \K#[0-9a-fA-F]{6}' "$CSS" || true)"
[[ -n "$seed" ]] || exit 0
token="$(cat "$TOKEN_FILE")"
cur="$(curl -fsS -H "Authorization: Bearer $token" "$LIBRA_URL/api/settings" | python3 -I -c 'import json,sys; print(json.dumps(json.load(sys.stdin).get("theme", {})))')"
new="$(python3 -I -c 'import json,sys; t=json.loads(sys.argv[1]); t["wallpaper_seed"]=sys.argv[2]; print(json.dumps(t))' "$cur" "$seed")"
curl -fsS -X PUT -H "Authorization: Bearer $token" -H 'Content-Type: application/json' -d "$new" "$LIBRA_URL/api/settings/theme" >/dev/null
