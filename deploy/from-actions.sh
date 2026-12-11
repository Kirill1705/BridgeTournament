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
public_ip=$(python3 - "$VPS_HOST" <<'PY'
import ipaddress
import socket
import sys

addresses = {record[4][0] for record in socket.getaddrinfo(sys.argv[1], 443, socket.AF_INET, socket.SOCK_STREAM)}
if len(addresses) != 1 or not ipaddress.IPv4Address(next(iter(addresses))).is_global:
    sys.exit("VPS_HOST must resolve to one public IPv4 address for the MCP certificate")
print(next(iter(addresses)))
PY
)

temporary=$(mktemp -d)
trap 'rm -rf -- "$temporary"' EXIT
printf '%s\n' "$VPS_SSH_KEY" > "$temporary/key"
printf '%s\n' "$VPS_SSH_KNOWN_HOSTS" > "$temporary/known_hosts"
options=(-4 -i "$temporary/key" -o "UserKnownHostsFile=$temporary/known_hosts"
  -o StrictHostKeyChecking=yes -o BatchMode=yes -o ConnectTimeout=15
  -o ServerAliveInterval=15 -o ServerAliveCountMax=3)
target="$VPS_USER@$VPS_HOST"
release="/opt/bridge-tournament/releases/$GITHUB_SHA"

ssh "${options[@]}" "$target" "mkdir -p '$release'"
# Explicit allowlist: no source tree, local .env files, caches or database dumps.
scp "${options[@]}" image.tar.gz deploy/docker-compose.yml deploy/deploy.sh \
  deploy/mcp-certbot.py deploy/telegram-profiles.json deploy/sync-telegram-profile.py "$target:$release/"
ssh "${options[@]}" "$target" "bash '$release/deploy.sh' '$GITHUB_SHA' '$public_ip'"

curl --noproxy '*' --silent --show-error --fail --connect-timeout 5 --max-time 15 --retry 2 \
  "https://$public_ip/.well-known/oauth-protected-resource" |
  python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin)["resource"] == f"https://{sys.argv[1]}/mcp" else "Unexpected MCP resource URL")' "$public_ip"
echo 'Public MCP HTTPS verified.'
