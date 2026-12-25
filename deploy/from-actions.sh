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
mode=${1:?Pass plan, full or frontend}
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
root=/opt/bridge-tournament
release="$root/releases/$GITHUB_SHA"
# Compare the inputs of both runtime images and the deployed configuration with
# the last successful release, even if a push was skipped or failed.
backend_id=$({
  printf '%s\n' "$public_ip"
  git ls-tree -r -z "$GITHUB_SHA" -- .dockerignore build.gradle settings.gradle gradle gradlew \
    src/main src/mcp/java src/mcp/resources src/web/java src/web/resources src/localApi/java src/vps \
    deploy third-party scripts/card-recognition models
} | sha256sum | cut -d' ' -f1)

if [[ "$mode" == plan ]]; then
  active=$(ssh "${options[@]}" "$target" "if test -s '$root/current/backend.id'; then cat '$root/current/backend.id'; fi")
  mode=full
  if [[ "$backend_id" == "$active" ]]; then mode=frontend; fi
  echo "Deployment plan: $mode (backend $backend_id)"
  echo "mode=$mode" >> "${GITHUB_OUTPUT:?Set GITHUB_OUTPUT}"
  exit 0
fi

[[ -s frontend.tar.gz ]]
files=(frontend.tar.gz deploy/deploy.sh deploy/publish-frontend.sh observability/config.alloy observability/production.yaml observability/containers.py)
if [[ "$mode" == full ]]; then
  [[ -s image.tar.gz ]]
  files+=(image.tar.gz deploy/docker-compose.yml deploy/mcp-certbot.py deploy/telegram-profiles.json deploy/sync-telegram-profile.py)
elif [[ "$mode" != frontend ]]; then
  exit 1
fi

: "${GRAFANA_METRICS_URL:?Set the production Prometheus endpoint}"
: "${GRAFANA_METRICS_USER:?Set the production Prometheus ID}"
: "${GRAFANA_LOGS_URL:?Set the production Loki endpoint}"
: "${GRAFANA_LOGS_USER:?Set the production Loki ID}"
: "${GRAFANA_WRITE_TOKEN:?Set the production Alloy write token}"
ssh "${options[@]}" "$target" "mkdir -p '$release'"
# Explicit allowlist: no source tree, local .env files, caches or database dumps.
scp "${options[@]}" "${files[@]}" "$target:$release/"
# Keep the write credential out of the release archive, SSH command line and logs.
printf '%s\n' "$GRAFANA_METRICS_URL" "$GRAFANA_METRICS_USER" "$GRAFANA_LOGS_URL" "$GRAFANA_LOGS_USER" "$GRAFANA_WRITE_TOKEN" |
  ssh "${options[@]}" "$target" "bash '$release/deploy.sh' '$GITHUB_SHA' '$public_ip' '$mode' '$backend_id' --cloud"

tar -xOf frontend.tar.gz index.html > "$temporary/index.html"
curl --noproxy '*' --silent --show-error --fail --connect-timeout 5 --max-time 15 --retry 2 \
  "https://$public_ip/" --output "$temporary/live.html"
cmp "$temporary/index.html" "$temporary/live.html"
echo 'Public website HTTPS verified.'
curl --noproxy '*' --silent --show-error --fail --connect-timeout 5 --max-time 15 --retry 2 \
  "https://$public_ip/.well-known/oauth-protected-resource" |
  python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin)["resource"] == f"https://{sys.argv[1]}/mcp" else "Unexpected MCP resource URL")' "$public_ip"
echo 'Public MCP HTTPS verified.'
