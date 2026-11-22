#!/usr/bin/env bash
set -euo pipefail
umask 077

revision=${1:?Pass the release ID}
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || { echo 'Invalid release ID' >&2; exit 1; }
root=${BRIDGE_DEPLOY_ROOT:-/opt/bridge-tournament}
project=${BRIDGE_DEPLOY_PROJECT:-bridgetournament-vps}
release="$root/releases/$revision"
image="bridge-tournament:$revision"
[[ -s "$root/.env" ]] || { echo 'Server .env has not been configured' >&2; exit 1; }
[[ -f "$release/docker-compose.yml" ]] || { echo 'Release Compose file is missing' >&2; exit 1; }
mkdir -p "$root/backups"
exec 9>"$root/deploy.lock"
flock -n 9 || { echo 'Another deployment is already running' >&2; exit 1; }
previous=$(readlink -f "$root/current" || true)

compose() {
  local directory=$1
  shift
  BRIDGE_IMAGE="bridge-tournament:$(basename "$directory")" docker compose \
    --env-file "$root/.env" --project-name "$project" --file "$directory/docker-compose.yml" "$@"
}

if [[ -s "$release/image.tar.gz" ]]; then
  docker image load --input "$release/image.tar.gz"
fi
[[ "$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.version"}}' "$image")" == "$revision" ]] \
  || { echo 'Image does not match the release' >&2; exit 1; }

compose "$release" up -d --wait --wait-timeout 90 postgres
backup="$root/backups/predeploy-$(date -u +%Y%m%dT%H%M%SZ)-$revision.dump"
if ! compose "$release" exec -T postgres sh -c 'pg_dump --format=custom --username="$POSTGRES_USER" --dbname="$POSTGRES_DB"' > "$backup"; then
  rm -f -- "$backup"
  echo 'Database backup failed; the bot has not been updated' >&2
  exit 1
fi

if ! compose "$release" up -d --no-build --wait --wait-timeout 180 app; then
  compose "$release" logs --tail 60 app >&2
  compose "$release" stop app
  if [[ -n "$previous" && "$previous" != "$release" && -f "$previous/docker-compose.yml" ]]; then
    echo 'New application did not become ready; restoring the previous image' >&2
    compose "$previous" up -d --no-build --wait --wait-timeout 180 app
  fi
  echo "Deployment failed. Database backup: $backup. Database is not automatically restored." >&2
  exit 1
fi

ln -sfn "$release" "$root/current.next"
mv -Tf "$root/current.next" "$root/current"
rm -f -- "$release/image.tar.gz"

# Keep the current and previous application images. A redeploy only knows the current release.
if [[ "$previous" != "$release" ]]; then
  previous_image="bridge-tournament:$(basename "${previous:-$release}")"
  while IFS= read -r candidate; do
    if [[ "$candidate" != "$image" && "$candidate" != "$previous_image" && "$candidate" != *'<none>'* ]]; then
      docker image rm "$candidate" || true
    fi
  done < <(docker image ls bridge-tournament --format '{{.Repository}}:{{.Tag}}')
fi
find "$root/backups" -maxdepth 1 -type f -name 'predeploy-*.dump' -printf '%f\n' \
  | sort -r | tail -n +8 | while IFS= read -r old; do rm -f -- "$root/backups/$old"; done

container=$(compose "$release" ps -q app)
docker stats --no-stream --format '{{.Name}}: {{.MemUsage}}' "$container"
echo "Deployment ready: $revision"
