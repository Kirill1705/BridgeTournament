#!/usr/bin/env bash
# Called under deploy.sh's lock. The container keeps the same read-only bind mount.
set -euo pipefail
umask 077
root=${1:?Pass the deployment directory}
archive=${2:?Pass the React archive}
ip=${3:?Pass the HTTPS IPv4 address}
site="$root/frontend"
stage=$(mktemp -d "$root/.frontend-XXXXXXXX")
publishing=false
cleanup() {
  if [[ "$publishing" == true ]]; then
    echo 'Frontend verification failed; restoring the previous page' >&2
    for name in favicon.svg index.html; do
      if [[ -f "$stage/old-$name" ]]; then
        mv -f "$stage/old-$name" "$site/$name"
      else
        rm -f -- "$site/$name"
      fi
    done
  fi
  rm -rf -- "$stage"
}
trap cleanup EXIT
fetch() {
  curl --noproxy '*' --fail --silent --show-error --connect-timeout 3 --max-time 10 \
    --connect-to "$ip:443:127.0.0.1:${BRIDGE_HTTPS_PORT:-443}" "https://$ip$1"
}

tar -xzf "$archive" -C "$stage" --no-same-owner --no-same-permissions
[[ -s "$stage/index.html" && -s "$stage/favicon.svg" && -d "$stage/assets" ]]
mapfile -t links < <(grep -oE '/assets/[A-Za-z0-9._-]+\.(js|css)"' "$stage/index.html" | tr -d '"')
grep -qE '/assets/[A-Za-z0-9._-]+\.js"' "$stage/index.html"
for path in "${links[@]}"; do
  [[ -s "$stage$path" ]] || { echo "Missing React bundle: $path" >&2; exit 1; }
done
install -d -m 755 "$site" "$site/assets"
# Vite uses content hashes. Leave older bundles available for open tabs.
for file in "$stage"/assets/*; do
  [[ -f "$file" && ! -L "$file" ]]
  chmod 644 "$file"
  touch "$file"
  mv -f "$file" "$site/assets/"
done
for path in "${links[@]}"; do
  fetch "$path" | cmp - "$site$path"
done
fetch /api/auth/session | grep -q '"csrfToken"'
for name in favicon.svg index.html; do
  if [[ -f "$site/$name" ]]; then cp -p "$site/$name" "$stage/old-$name"; fi
  chmod 644 "$stage/$name"
  touch "$stage/$name"
done
publishing=true
mv -f "$stage/favicon.svg" "$site/favicon.svg"
mv -f "$stage/index.html" "$site/index.html"
fetch / | cmp - "$site/index.html"
fetch /director | cmp - "$site/index.html"
publishing=false
find "$site/assets" -maxdepth 1 -type f -mtime +30 -delete || echo 'Could not prune old bundles' >&2
echo "Frontend verified over HTTPS (${#links[@]} entry assets)."
