#!/usr/bin/env bash
set -euo pipefail

if [[ $EUID == 0 ]]; then
    echo 'Запускайте этот скрипт от своего пользователя, без sudo.' >&2
    exit 1
fi

task_guard_dir="$HOME/.local/lib/bridge-vpn-guard"
test -r "$task_guard_dir/rescue_network.py"
test -r /usr/local/lib/bridge-vpn-guard/network_cleanup.py
# Authenticate before stopping anything, so a cancelled prompt leaves VPN intact.
sudo -v

systemctl --user disable --now bridge-vpn-guard.timer
sudo systemctl disable --now bridge-vpn-sleep.service
PYTHONPATH="$task_guard_dir" python3 - <<'PY'
import guard
from rescue_network import stop_desktop_client

stop_desktop_client()
guard.SLEEP_STATE.unlink(missing_ok=True)
PY

if [[ $(systemctl show --property=LoadState --value bridge-vpn-network-reset.service) != not-found ]]; then
    sudo systemctl stop bridge-vpn-network-reset.service
fi
sudo systemctl disable AmneziaVPN.service
# --sleep is the installed helper's cleanup mode that leaves the daemon stopped.
sudo /usr/bin/python3 /usr/local/lib/bridge-vpn-guard/network_cleanup.py --sleep

echo 'Amnezia и сторож остановлены, автозапуск отключён. Сетевые настройки Amnezia очищены.'
