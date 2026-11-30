#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${VPS_HOST:?Set VPS_HOST}"
: "${VPS_USER:?Set VPS_USER}"
: "${VPS_SSH_KEY:?Set VPS_SSH_KEY}"
: "${VPS_SSH_KNOWN_HOSTS:?Set VPS_SSH_KNOWN_HOSTS}"
: "${GITHUB_SHA:?Set GITHUB_SHA}"
[[ "$VPS_HOST" =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ ]]
[[ "$VPS_USER" =~ ^[a-z_][a-z0-9_-]*$ ]]
[[ "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]]
[[ -s image.tar.gz ]]

temporary=$(mktemp -d)
trap 'rm -rf -- "$temporary"' EXIT
printf '%s\n' "$VPS_SSH_KEY" > "$temporary/key"
printf '%s\n' "$VPS_SSH_KNOWN_HOSTS" > "$temporary/known_hosts"
options=(-i "$temporary/key" -o "UserKnownHostsFile=$temporary/known_hosts"
  -o StrictHostKeyChecking=yes -o BatchMode=yes -o ConnectTimeout=15
  -o ServerAliveInterval=15 -o ServerAliveCountMax=3)
target="$VPS_USER@$VPS_HOST"
release="/opt/bridge-tournament/releases/$GITHUB_SHA"

ssh "${options[@]}" "$target" "mkdir -p '$release'"
# Explicit allowlist: no source tree, local .env files, caches or database dumps.
scp "${options[@]}" image.tar.gz deploy/docker-compose.yml deploy/deploy.sh \
  deploy/telegram-profiles.json deploy/sync-telegram-profile.py "$target:$release/"
ssh "${options[@]}" "$target" "bash '$release/deploy.sh' '$GITHUB_SHA'"
