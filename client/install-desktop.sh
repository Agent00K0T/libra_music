#!/bin/bash
# Установка приложения для ПК: собранная программа → ~/.local/opt/libra-music, запуск — ~/.local/bin/libra-music,
# ярлык — ~/.local/share/applications/libra-music.desktop. Сборка: ./gradlew :composeApp:createDistributable
# (JAVA_HOME=~/.local/opt/jdk-21). Повторный запуск обновляет программу; настройки и кэш не трогаются
# (~/.local/share/libra-music, ~/.cache/libra-music).
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
SRC="$HERE/composeApp/build/compose/binaries/main/app/libra-music"
DEST="$HOME/.local/opt/libra-music"
[[ -x $SRC/bin/libra-music ]] || { echo "нет сборки: $SRC"; exit 1; }
rm -rf "$DEST.new" && cp -a "$SRC" "$DEST.new"
rm -rf "$DEST" && mv "$DEST.new" "$DEST"
install -Dm644 "$HERE/composeApp/src/desktopMain/resources/libra-music.svg" "$HOME/.local/share/icons/hicolor/scalable/apps/libra-music.svg"
install -d "$HOME/.local/bin"
cat > "$HOME/.local/bin/libra-music" <<'SH'
#!/bin/bash
# Libra Music для ПК. Окно Java через XWayland: Umbriel не рисует рамку вокруг окна (non-reparenting),
# без этой переменной Java не замечает новый размер окна и рисует только часть (чёрная полоса справа)
export _JAVA_AWT_WM_NONREPARENTING=1
exec "$HOME/.local/opt/libra-music/bin/libra-music" "$@"
SH
chmod +x "$HOME/.local/bin/libra-music"
cat > "$HOME/.local/share/applications/libra-music.desktop" <<DESK
[Desktop Entry]
Type=Application
Name=Libra Music
Comment=Своя музыка со своего сервера
Exec=$HOME/.local/bin/libra-music
Icon=libra-music
Categories=AudioVideo;Audio;Player;
StartupWMClass=libra-music
DESK
echo "установлено: $DEST"
