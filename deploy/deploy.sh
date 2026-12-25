#!/usr/bin/env bash
set -euo pipefail
umask 077

revision=${1:?Pass the release ID}
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || { echo 'Invalid release ID' >&2; exit 1; }
public_ip=$(python3 -c 'import ipaddress, sys; print(ipaddress.IPv4Address(sys.argv[1]))' "${2:?Pass the HTTPS IPv4 address}")
mode=${3:?Pass full or frontend}
backend_id=${4:?Pass the backend build ID}
[[ "$mode" == full || "$mode" == frontend ]] && [[ "$backend_id" =~ ^[0-9a-f]{64}$ ]] || exit 1
root=${BRIDGE_DEPLOY_ROOT:-/opt/bridge-tournament}
project=${BRIDGE_DEPLOY_PROJECT:-bridgetournament-vps}
release="$root/releases/$revision"
image="bridge-tournament:$revision"
recognition_image="bridge-hand-recognition:$revision"
[[ -s "$root/.env" ]] || { echo 'Server .env has not been configured' >&2; exit 1; }
[[ -s "$release/frontend.tar.gz" && -s "$release/publish-frontend.sh" ]] || { echo 'Frontend release is missing' >&2; exit 1; }
command -v curl >/dev/null
exec 9>"$root/deploy.lock"
flock -n 9 || { echo 'Another deployment is already running' >&2; exit 1; }
previous=$(readlink -f "$root/current" || true)
echo "Deploying $revision mode=$mode backend=$backend_id previous=$previous"

receive_monitoring() {
  local metrics_url metrics_user logs_url logs_user token
  IFS= read -r metrics_url && IFS= read -r metrics_user && IFS= read -r logs_url &&
    IFS= read -r logs_user && IFS= read -r token || { echo 'Incomplete Alloy settings' >&2; exit 1; }
  if [[ ! "$metrics_url" =~ ^https://[a-zA-Z0-9.-]+\.grafana\.net/api/prom/push$ ||
        ! "$logs_url" =~ ^https://[a-zA-Z0-9.-]+\.grafana\.net/loki/api/v1/push$ ||
        "$metrics_url$logs_url" == *'.internal.grafana.net/'* ||
        ! "$metrics_user" =~ ^[0-9]+$ || ! "$logs_user" =~ ^[0-9]+$ ||
        ! "$token" =~ ^glc_[a-zA-Z0-9._+/=-]+$ ]]; then
    echo 'Invalid production Alloy settings' >&2
    exit 1
  fi
  pending_settings=$(mktemp "$root/.env.observability.XXXXXXXX")
  trap 'rm -f -- "$pending_settings"' EXIT
  printf 'GRAFANA_METRICS_URL=%s\nGRAFANA_METRICS_USER=%s\nGRAFANA_LOGS_URL=%s\nGRAFANA_LOGS_USER=%s\nGRAFANA_WRITE_TOKEN=%s\n' \
    "$metrics_url" "$metrics_user" "$logs_url" "$logs_user" "$token" > "$pending_settings"
  echo 'Validated production telemetry settings over SSH.'
}

if [[ ${5:-} == --cloud ]]; then receive_monitoring; fi

publish_frontend() {
  bash "$release/publish-frontend.sh" "$root" "$release/frontend.tar.gz" "$public_ip"
}

record_frontend() {
  printf '%s\n' "$revision" > "$root/frontend.revision.next"
  mv -f "$root/frontend.revision.next" "$root/frontend.revision"
  rm -f -- "$release/frontend.tar.gz"
}

sync_monitoring() {
  local collector=${BRIDGE_TELEMETRY_PROJECT:-bridge-telemetry}
  local settings="$root/.env.observability"
  local folder="$root/observability"
  mkdir -p "$folder"
  install -d -m 755 "$folder/stats"
  local changed=false
  if [[ -n ${pending_settings:-} ]]; then
    if ! cmp -s "$pending_settings" "$settings"; then
      mv -fT "$pending_settings" "$settings"
      rm -f -- "$folder/.applied"
      changed=true
      echo 'Updated VPS telemetry settings.'
    fi
    chmod 600 "$settings"
  fi
  for file in production.yaml config.alloy containers.py; do
    if ! cmp -s "$release/$file" "$folder/$file"; then
      rm -f -- "$folder/.applied"
      install -m 644 "$release/$file" "$folder/$file"
      changed=true
    fi
  done
  [[ -s "$settings" ]] || { echo 'Cloud export disabled: no server .env.observability'; return 0; }
  python3 "$folder/containers.py" "$project" "$folder/stats" --schedule ||
    echo '::warning::Docker statistics unavailable. Check the deployment user crontab and Docker access.' >&2
  if [[ "$changed" == true || "$mode" == full || ! -e "$folder/.applied" || "$settings" -nt "$folder/.applied" ]] ||
     [[ -z $(docker ps -q --filter "label=com.docker.compose.project=$collector" --filter label=com.docker.compose.service=alloy) ]]; then
    echo "Updating telemetry collector for backend project $project"
    MCP_PUBLIC_IP="$public_ip" BRIDGE_DEPLOY_PROJECT="$project" docker compose -p "$collector" --env-file "$settings" -f "$folder/production.yaml" \
      up -d --force-recreate --wait --wait-timeout 60 alloy
    touch "$folder/.applied"
  fi
}

if [[ "$mode" == frontend ]]; then
  # Actions may have spent several minutes building since checking the live release.
  if [[ ! -s "$root/current/backend.id" || "$(<"$root/current/backend.id")" != "$backend_id" ]]; then
    echo 'Active backend changed during the build. Rerun deployment.' >&2
    exit 1
  fi
  publish_frontend
  record_frontend
  sync_monitoring
  echo "Frontend ready: $revision. Backend unchanged."
  exit 0
fi

[[ -f "$release/docker-compose.yml" ]] || { echo 'Release Compose file is missing' >&2; exit 1; }
[[ -f "$release/mcp-certbot.py" ]] || { echo 'MCP certificate maintenance script is missing' >&2; exit 1; }
mkdir -p "$root/backups"
install -d -m 755 "$root/frontend"
printf 'MCP_PUBLIC_IP=%s\n' "$public_ip" > "$release/mcp-public.env.next"
mv -f -- "$release/mcp-public.env.next" "$release/mcp-public.env"

compose() {
  local directory=$1
  shift
  local tag
  tag=$(basename "$directory")
  local env_files=(--env-file "$root/.env")
  if [[ -f "$directory/mcp-public.env" ]]; then
    env_files+=(--env-file "$directory/mcp-public.env")
  fi
  env -u MCP_PUBLIC_IP BRIDGE_FRONTEND_DIR="$root/frontend" \
    BRIDGE_IMAGE="bridge-tournament:$tag" BRIDGE_HAND_RECOGNITION_IMAGE="bridge-hand-recognition:$tag" docker compose \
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

if ! compose "$release" up -d --no-build --wait --wait-timeout 180 app || ! publish_frontend; then
  compose "$release" logs --tail 60 app hand-recognition >&2 || true
  if [[ "$previous" == "$release" ]]; then
    echo "Redeploy failed. Leaving the current services in place. Database backup: $backup" >&2
    exit 1
  fi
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

printf '%s\n' "$backend_id" > "$release/backend.id.next"
mv -f "$release/backend.id.next" "$release/backend.id"
ln -sfn "$release" "$root/current.next"
mv -Tf "$root/current.next" "$root/current"
record_frontend
rm -f -- "$release/image.tar.gz"
sync_monitoring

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
