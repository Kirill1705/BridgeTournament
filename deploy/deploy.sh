#!/usr/bin/env bash
set -euo pipefail
umask 077

revision=${1:?Pass the release ID}
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || { echo 'Invalid release ID' >&2; exit 1; }
root=${BRIDGE_DEPLOY_ROOT:-/opt/bridge-tournament}
project=${BRIDGE_DEPLOY_PROJECT:-bridgetournament-vps}
release="$root/releases/$revision"
image="bridge-tournament:$revision"
recognition_image="bridge-hand-recognition:$revision"
[[ -s "$root/.env" ]] || { echo 'Server .env has not been configured' >&2; exit 1; }
[[ -f "$release/docker-compose.yml" ]] || { echo 'Release Compose file is missing' >&2; exit 1; }
[[ -f "$release/mcp-certbot.py" ]] || { echo 'MCP certificate maintenance script is missing' >&2; exit 1; }
mkdir -p "$root/backups"
exec 9>"$root/deploy.lock"
flock -n 9 || { echo 'Another deployment is already running' >&2; exit 1; }
previous=$(readlink -f "$root/current" || true)
if [[ -n "${2:-}" ]]; then
  public_ip=$(python3 -c 'import ipaddress, sys; print(ipaddress.IPv4Address(sys.argv[1]))' "$2")
  printf 'MCP_PUBLIC_IP=%s\n' "$public_ip" > "$release/mcp-public.env.next"
  mv -f -- "$release/mcp-public.env.next" "$release/mcp-public.env"
fi
[[ -s "$release/mcp-public.env" ]] || { echo 'Pass the public IPv4 address as the second argument' >&2; exit 1; }

compose() {
  local directory=$1
  shift
  local tag
  tag=$(basename "$directory")
  local env_files=(--env-file "$root/.env")
  if [[ -f "$directory/mcp-public.env" ]]; then
    env_files+=(--env-file "$directory/mcp-public.env")
  fi
  env -u MCP_PUBLIC_IP BRIDGE_IMAGE="bridge-tournament:$tag" BRIDGE_HAND_RECOGNITION_IMAGE="bridge-hand-recognition:$tag" docker compose \
    "${env_files[@]}" --project-name "$project" --file "$directory/docker-compose.yml" "$@"
}

if [[ -s "$release/image.tar.gz" ]]; then
  docker image load --input "$release/image.tar.gz"
fi
for release_image in "$image" "$recognition_image"; do
  [[ "$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.version"}}' "$release_image")" == "$revision" ]] \
    || { echo "Image does not match the release: $release_image" >&2; exit 1; }
done

compose "$release" up -d --wait --wait-timeout 90 postgres
backup="$root/backups/predeploy-$(date -u +%Y%m%dT%H%M%SZ)-$revision.dump"
if ! compose "$release" exec -T postgres sh -c 'pg_dump --format=custom --username="$POSTGRES_USER" --dbname="$POSTGRES_DB"' > "$backup"; then
  rm -f -- "$backup"
  echo 'Database backup failed; the bot has not been updated' >&2
  exit 1
fi

if ! compose "$release" up -d --no-build --wait --wait-timeout 180 certbot; then
  compose "$release" logs --tail 60 certbot >&2 || true
  if [[ "$previous" != "$release" ]]; then
    compose "$release" stop certbot || true
    if [[ -n "$previous" && -f "$previous/mcp-certbot.py" ]]; then
      compose "$previous" up -d --no-build certbot || true
    fi
  fi
  echo 'MCP certificate is unavailable; the bot has not been updated' >&2
  exit 1
fi

if ! compose "$release" up -d --no-build --wait --wait-timeout 180 app; then
  compose "$release" logs --tail 60 app hand-recognition >&2 || true
  compose "$release" stop app hand-recognition || true
  if [[ -z "$previous" || ! -f "$previous/mcp-certbot.py" ]]; then
    compose "$release" stop certbot || true
  fi
  if [[ -n "$previous" && "$previous" != "$release" && -f "$previous/docker-compose.yml" ]]; then
    echo 'New release did not become ready; restoring the previous release' >&2
    compose "$previous" up -d --no-build --wait --wait-timeout 180 app
  fi
  echo "Deployment failed. Database backup: $backup. Database is not automatically restored." >&2
  exit 1
fi

ln -sfn "$release" "$root/current.next"
mv -Tf "$root/current.next" "$root/current"
rm -f -- "$release/image.tar.gz"

# Keep both services' images for the current and previous releases.
# A redeploy only knows the current release, so leave the retained images alone.
if [[ "$previous" != "$release" ]]; then
  previous_revision=$(basename "${previous:-$release}")
  for repository in bridge-tournament bridge-hand-recognition; do
    while IFS= read -r candidate; do
      if [[ "$candidate" != "$repository:$revision" && "$candidate" != "$repository:$previous_revision" && "$candidate" != *'<none>'* ]]; then
        docker image rm "$candidate" || true
      fi
    done < <(docker image ls "$repository" --format '{{.Repository}}:{{.Tag}}')
  done
fi
find "$root/backups" -maxdepth 1 -type f -name 'predeploy-*.dump' -printf '%f\n' \
  | sort -r | tail -n +8 | while IFS= read -r old; do rm -f -- "$root/backups/$old"; done

mapfile -t containers < <(compose "$release" ps -q app hand-recognition)
if ((${#containers[@]})); then
  docker stats --no-stream --format '{{.Name}}: {{.MemUsage}}' "${containers[@]}"
fi
echo "Deployment ready: $revision"
