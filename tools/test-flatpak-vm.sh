#!/usr/bin/env bash
# Проверяет обновление Flatpak в отдельном слое существующей тестовой ВМ.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
[[ $# == 2 ]] || { echo "Использование: $0 ОБРАЗ-ВМ ИМЯ" >&2; exit 1; }
base=$(realpath "$1")
label=$2
[[ "$label" =~ ^[a-zA-Z0-9_-]+$ && -f "$base" ]] || { echo 'Неверное имя или отсутствует образ ВМ.' >&2; exit 1; }
for cmd in qemu-img qemu-system-x86_64 genisoimage timeout sha256sum; do
  command -v "$cmd" >/dev/null || { echo "Не найдено: $cmd" >&2; exit 1; }
done
[[ -w /dev/kvm ]] || { echo 'Нет доступа к KVM.' >&2; exit 1; }
bundle="$project/dist/flatpak/libra-music-test.flatpak"
skiko="$project/dist/flatpak/build/files/lib/libra-music/lib/app/libskiko-linux-x64.so"
[[ -s "$bundle" && -f "$skiko" ]] || { echo 'Сначала соберите пробный Flatpak.' >&2; exit 1; }
sha=$(sha256sum "$skiko" | cut -d' ' -f1)
mkdir -p "$project/dist/vm-tests"
work=$(mktemp -d "$project/dist/vm-tests/.release-$label.XXXXXXXX")
mkdir "$work/seed"
cat > "$work/seed/user-data" <<'DATA'
#cloud-config
write_files:
  - path: /root/libra-release-check.sh
    permissions: '0700'
    content: |
      #!/bin/bash
      set -euxo pipefail
      exec > >(tee /dev/ttyS0 /root/libra-release-check.log) 2>&1
      trap 'rc=$?; echo LIBRA_VM_RESULT=$rc; sync; systemctl --no-block poweroff' EXIT
      mkdir -p /mnt/libra-cd
      mount -o ro /dev/sr0 /mnt/libra-cd
      cp /mnt/libra-cd/libra.flatpak /root/libra-release.flatpak
      mkdir -p /root/.var/app/music.libra.Libra/config
      printf 'libra-update-test\n' > /root/.var/app/music.libra.Libra/config/update-check.txt
      flatpak install --noninteractive --bundle --reinstall /root/libra-release.flatpak
      grep -Fx libra-update-test /root/.var/app/music.libra.Libra/config/update-check.txt
      flatpak run --command=sh music.libra.Libra -c 'printf "%s  %s\n" SKIKO_HASH /app/lib/libra-music/lib/app/libskiko-linux-x64.so | sha256sum -c; grep -Fx "JAVA_VERSION=\"21.0.13.1\"" /app/lib/libra-music/lib/runtime/release; gst-launch-1.0 -q audiotestsrc num-buffers=10 ! audioconvert ! fakesink'
      dbus-run-session -- xvfb-run -a bash -c 'flatpak run music.libra.Libra > /root/libra-release-app.log 2>&1 & app=$!; trap "kill $app 2>/dev/null || true" EXIT; sleep 15; kill -0 "$app"'
      cat /root/libra-release-app.log
      ! grep -E 'HeadlessException|Exception in thread|Error:.*not found' /root/libra-release-app.log
      echo LIBRA_VM_CHECKS_PASSED
runcmd:
  - /root/libra-release-check.sh
DATA
sed -i "s/SKIKO_HASH/$sha/g" "$work/seed/user-data"
printf 'instance-id: %s\nlocal-hostname: libra-test\n' "$(basename "$work")" > "$work/seed/meta-data"
genisoimage -quiet -output "$work/seed.iso" -volid cidata -joliet -rock -graft-points "user-data=$work/seed/user-data" "meta-data=$work/seed/meta-data" "libra.flatpak=$bundle"
qemu-img create -q -f qcow2 -F qcow2 -b "$base" "$work/test.qcow2"
if ! timeout 600 qemu-system-x86_64 -enable-kvm -cpu host -smp 2 -m 2048 -drive "file=$work/test.qcow2,if=virtio,format=qcow2" -cdrom "$work/seed.iso" -netdev user,id=net0 -device virtio-net-pci,netdev=net0 -display none -serial "file:$work/serial.log" -no-reboot; then
  echo "Ошибка виртуальной машины $label. Журнал: $work/serial.log" >&2
  exit 1
fi
if ! grep -q '^.*LIBRA_VM_RESULT=0' "$work/serial.log" || ! grep -q '^.*LIBRA_VM_CHECKS_PASSED' "$work/serial.log"; then
  echo "Проверка $label не завершилась успешно. Журнал: $work/serial.log" >&2
  exit 1
fi
printf '%s\n' "$work/serial.log"
echo "Проверка $label прошла: обновление, тестовый файл, Skiko, синтетическое аудио и запуск процесса."
echo 'Это подготовленная ВМ; окно, сервер и настоящее воспроизведение здесь отдельно не проверяются.'
