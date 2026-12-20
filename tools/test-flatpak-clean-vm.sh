#!/usr/bin/env bash
# Чистая установка и обновление Flatpak в новом слое исходного cloud-образа.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
[[ $# == 2 ]] || { echo 'Использование: test-flatpak-clean-vm.sh ОБРАЗ debian|fedora' >&2; exit 1; }
base=$(realpath "$1")
os=$2
[[ -f "$base" && ( "$os" == debian || "$os" == fedora ) ]] || { echo 'Неверный образ или система.' >&2; exit 1; }
for command in qemu-img qemu-system-x86_64 genisoimage timeout sha256sum; do
  command -v "$command" >/dev/null || { echo "Не найдено: $command" >&2; exit 1; }
done
[[ -w /dev/kvm ]] || { echo 'Нет доступа к KVM.' >&2; exit 1; }
bundle="$project/dist/flatpak/libra-music-test.flatpak"
skiko="$project/dist/flatpak/build/files/lib/libra-music/lib/app/libskiko-linux-x64.so"
[[ -s "$bundle" && -s "$skiko" ]] || { echo 'Сначала соберите Flatpak.' >&2; exit 1; }
sha=$(sha256sum "$skiko" | cut -d' ' -f1)
mkdir -p "$project/dist/vm-tests"
work=$(mktemp -d "$project/dist/vm-tests/.clean-$os.XXXXXXXX")
mkdir "$work/seed"
if [[ "$os" == debian ]]; then
  install='export DEBIAN_FRONTEND=noninteractive; apt-get update -qq; apt-get install -y --no-install-recommends flatpak xvfb xauth dbus-x11 ca-certificates'
else
  install='dnf install -y --disablerepo=fedora-cisco-openh264 --setopt=install_weak_deps=False flatpak xorg-x11-server-Xvfb xorg-x11-xauth dbus-x11 ca-certificates'
fi
cat > "$work/seed/user-data" <<'DATA'
#cloud-config
write_files:
  - path: /root/libra-clean-check.sh
    permissions: '0700'
    content: |
      #!/bin/bash
      set -euxo pipefail
      exec > >(tee /dev/ttyS0 /root/libra-clean-check.log) 2>&1
      trap 'rc=$?; echo LIBRA_VM_RESULT=$rc; sync; systemctl --no-block poweroff' EXIT
      INSTALL_PACKAGES
      mkdir -p /mnt/libra-cd
      mount -o ro /dev/sr0 /mnt/libra-cd
      flatpak remote-add --system --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
      flatpak install --system --noninteractive --bundle /mnt/libra-cd/libra.flatpak
      flatpak run --command=sh music.libra.Libra -c 'mkdir -p "$XDG_DATA_HOME/libra-music"; printf "theme_source=CUSTOM\n" > "$XDG_DATA_HOME/libra-music/prefs.properties"'
      flatpak install --system --noninteractive --bundle --reinstall /mnt/libra-cd/libra.flatpak
      flatpak run --command=sh music.libra.Libra -c 'grep -Fx "theme_source=CUSTOM" "$XDG_DATA_HOME/libra-music/prefs.properties"; printf "%s  %s\n" SKIKO_HASH /app/lib/libra-music/lib/app/libskiko-linux-x64.so | sha256sum -c; grep -Fx "JAVA_VERSION=\"21.0.13.1\"" /app/lib/libra-music/lib/runtime/release'
      dbus-run-session -- xvfb-run -a bash -c 'export SKIKO_RENDER_API=SOFTWARE; flatpak run music.libra.Libra > /root/libra-clean-app.log 2>&1 & app=$!; trap "kill $app 2>/dev/null || true" EXIT; sleep 15; kill -0 "$app"'
      cat /root/libra-clean-app.log
      ! grep -E 'HeadlessException|Exception in thread|Error:.*not found' /root/libra-clean-app.log
      echo LIBRA_CLEAN_CHECKS_PASSED
runcmd:
  - /root/libra-clean-check.sh
DATA
sed -i "s|INSTALL_PACKAGES|$install|; s/SKIKO_HASH/$sha/g" "$work/seed/user-data"
printf 'instance-id: %s\nlocal-hostname: libra-clean-test\n' "$(basename "$work")" > "$work/seed/meta-data"
genisoimage -quiet -output "$work/seed.iso" -volid cidata -joliet -rock -graft-points "user-data=$work/seed/user-data" "meta-data=$work/seed/meta-data" "libra.flatpak=$bundle"
qemu-img create -q -f qcow2 -F qcow2 -b "$base" "$work/test.qcow2"
qemu-img resize -q "$work/test.qcow2" 20G
printf 'Проверка %s; журнал: %s\n' "$os" "$work/serial.log"
if ! timeout 1800 qemu-system-x86_64 -enable-kvm -cpu host -smp 2 -m 3072 -drive "file=$work/test.qcow2,if=virtio,format=qcow2" -cdrom "$work/seed.iso" -netdev user,id=net0 -device virtio-net-pci,netdev=net0 -display none -serial "file:$work/serial.log" -no-reboot; then
  echo "Ошибка виртуальной машины $os. Журнал: $work/serial.log" >&2; exit 1
fi
if ! grep -q '^.*LIBRA_VM_RESULT=0' "$work/serial.log" || ! grep -q '^.*LIBRA_CLEAN_CHECKS_PASSED' "$work/serial.log"; then
  echo "Проверка $os не завершена. Журнал: $work/serial.log" >&2; exit 1
fi
echo "Чистая установка, сохранение настройки при обновлении и запуск в $os прошли."
echo 'Видимое окно, настоящий звук и вход на сервер этим тестом не подтверждаются.'
