#!/usr/bin/env bash
# Первый администратор Navidrome через локальный интерфейс без браузера.
# Использование: create-admin.sh <имя_администратора> [порт=4533]
# Пароль: переменная LIBRA_ADMIN_PASSWORD или ввод с терминала (не выводится).
set -euo pipefail
if [[ $# -lt 1 || $# -gt 2 ]]; then
  echo "Использование: $0 <имя_администратора> [порт=4533]" >&2
  exit 2
fi
username=$1
port=${2:-4533}
[[ -n "$username" ]] || { echo "Имя администратора пустое." >&2; exit 1; }
case "$port" in (*[!0-9]*|'') echo "Неверный порт: $port" >&2; exit 1;; esac
if [[ -z "${LIBRA_ADMIN_PASSWORD:-}" ]]; then
  read -rsp "Пароль: " password; echo
  read -rsp "Повторите пароль: " password2; echo
  [[ "$password" == "$password2" ]] || { echo "Пароли не совпадают." >&2; exit 1; }
else
  password=$LIBRA_ADMIN_PASSWORD
fi
[[ -n "$password" ]] || { echo "Пароль пустой." >&2; exit 1; }
esc() { printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g'; }
body=$(printf '{"username":"%s","password":"%s"}' "$(esc "$username")" "$(esc "$password")")
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 8 -X POST -H 'Content-Type: application/json' -d "$body" "http://127.0.0.1:$port/auth/createAdmin" || echo 000)
case "$code" in
  200|201) echo "Администратор создан." ;;
  *) echo "Не удалось создать администратора: сервер ответил $code. Возможно, он уже создан." >&2; exit 1 ;;
esac
