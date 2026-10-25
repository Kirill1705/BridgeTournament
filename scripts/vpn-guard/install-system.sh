#!/usr/bin/env bash
set -euo pipefail

if [[ $(id -u) != 0 ]]; then
    echo 'Run with sudo or pkexec, passing the desktop username as the first argument.' >&2
    exit 1
fi

task_user=${1:?Desktop username is required}
if [[ ! $task_user =~ ^[a-z_][a-z0-9_-]*$ ]]; then
    echo 'Invalid desktop username' >&2
    exit 1
fi
task_source=$(cd -- "$(dirname -- "$0")" && pwd)
task_uid=$(id -u "$task_user")
task_group=$(id -gn "$task_user")
task_home=$(getent passwd "$task_user" | cut -d: -f6)
task_lib="$task_home/.local/lib/bridge-vpn-guard"
task_units="$task_home/.config/systemd/user"

# This installer upgrades the existing guard; it never starts a VPN or a bot.
test -f "$task_lib/guard.py"
test -f "$task_units/bridge-vpn-guard.service"
test -f "$task_units/bridge-vpn-resume.service"
task_backup="$task_lib/backup-$(date +%Y%m%d-%H%M%S)"
install -d -m 0700 -o "$task_user" -g "$task_group" "$task_backup"
cp -- "$task_lib/guard.py" "$task_lib/network_cleanup.py" "$task_lib/sleep_cycle.py" "$task_backup/"
chown -R "$task_user:$task_group" "$task_backup"

task_user_systemctl() {
    runuser -u "$task_user" -- env "XDG_RUNTIME_DIR=/run/user/$task_uid" \
        "DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/$task_uid/bus" \
        /usr/bin/systemctl --user "$@"
}

task_timer_active=0
if task_user_systemctl is-active --quiet bridge-vpn-guard.timer; then
    task_timer_active=1
fi
task_user_systemctl stop bridge-vpn-guard.timer bridge-vpn-guard.service
task_resume_timer() {
    if [[ $task_timer_active == 1 ]]; then
        task_user_systemctl start bridge-vpn-guard.timer
    fi
}
trap task_resume_timer EXIT

install -d -m 0755 /usr/local/lib/bridge-vpn-guard
install -m 0644 "$task_source/network_cleanup.py" /usr/local/lib/bridge-vpn-guard/network_cleanup.py
install -m 0644 "$task_source/bridge-vpn-network-reset.service" /etc/systemd/system/bridge-vpn-network-reset.service
install -m 0644 "$task_source/org.local.bridge-vpn-guard.network-reset.policy" /usr/share/polkit-1/actions/org.local.bridge-vpn-guard.network-reset.policy
sed "s/@USER@/$task_user/g" "$task_source/51-bridge-vpn-network-reset.rules" \
    > /etc/polkit-1/rules.d/51-bridge-vpn-network-reset.rules
chmod 0644 /etc/polkit-1/rules.d/51-bridge-vpn-network-reset.rules

for task_file in guard.py network_cleanup.py sleep_cycle.py; do
    install -m 0644 -o "$task_user" -g "$task_group" "$task_source/$task_file" "$task_lib/$task_file.new"
    mv -- "$task_lib/$task_file.new" "$task_lib/$task_file"
done
for task_unit in bridge-vpn-guard bridge-vpn-resume; do
    install -d -m 0755 -o "$task_user" -g "$task_group" "$task_units/$task_unit.service.d"
    printf '[Service]\nTimeoutStartSec=480\n' > "$task_units/$task_unit.service.d/90-bounded-network-recovery.conf"
    chown "$task_user:$task_group" "$task_units/$task_unit.service.d/90-bounded-network-recovery.conf"
done
systemctl daemon-reload
task_user_systemctl daemon-reload
echo "Guard upgraded. Previous scripts: $task_backup"
