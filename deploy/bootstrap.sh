#!/usr/bin/env bash
set -euo pipefail
umask 077

[[ "$EUID" == 0 ]] || { echo 'Run once as root on the VPS' >&2; exit 1; }
public_key=${1:?Pass the deployment public-key file}
ssh-keygen -l -f "$public_key" >/dev/null
public_key_content=$(cat "$public_key")
[[ "$public_key_content" == ssh-ed25519\ * && "$public_key_content" != *$'\n'* ]] \
  || { echo 'Pass exactly one Ed25519 public key' >&2; exit 1; }
docker compose version >/dev/null

user=bridge-deploy
if ! id "$user" >/dev/null 2>&1; then
  useradd --create-home --shell /bin/bash "$user"
fi
usermod -aG docker "$user"
deploy_home=$(getent passwd "$user" | cut -d: -f6)
install -d -m 700 -o "$user" -g "$user" "$deploy_home/.ssh"
authorized="$deploy_home/.ssh/authorized_keys"
touch "$authorized"
entry="restrict $public_key_content"
if ! grep -Fxq "$entry" "$authorized"; then
  printf '%s\n' "$entry" >> "$authorized"
fi
chown "$user:$user" "$authorized"
chmod 600 "$authorized"
install -d -m 750 -o "$user" -g "$user" /opt/bridge-tournament \
  /opt/bridge-tournament/releases /opt/bridge-tournament/backups
echo 'Deployment user and directories are ready; existing services were not restarted.'
