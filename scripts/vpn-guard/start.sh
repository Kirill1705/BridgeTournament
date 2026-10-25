#!/usr/bin/env bash
set -euo pipefail

if [[ $EUID == 0 ]]; then
    echo 'Запускайте этот скрипт от своего пользователя, без sudo.' >&2
    exit 1
fi

task_guard_dir="$HOME/.local/lib/bridge-vpn-guard"
test -r "$task_guard_dir/guard.py"
sudo -v

sudo systemctl enable --now AmneziaVPN.service
sudo systemctl enable bridge-vpn-sleep.service
systemctl --user stop bridge-vpn-resume.service
rm -f -- "$HOME/.local/state/bridge-vpn-guard/sleep.json"
systemctl --user reset-failed bridge-vpn-guard.service bridge-vpn-resume.service amnezia-bridge-vpn.service
systemctl --user start amnezia-bridge-vpn.service
systemctl --user enable --now bridge-vpn-guard.timer

echo 'Amnezia и сторож включены. Автозапуск и восстановление после сна включены.'
