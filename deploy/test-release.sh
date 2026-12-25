#!/usr/bin/env bash
# Exercise the packaged app, its actual Compose settings and HTTPS without a Telegram connection.
set -euo pipefail
image=${1:?Pass the application image}
work=$(mktemp -d -t bridge-XXXXXXXXXX)
network="bridge-test-${work##*/}"
db="$network-db"
app="$network-app"
export BRIDGE_DEPLOY_PROJECT="${network,,}"
export BRIDGE_TELEMETRY_PROJECT="$BRIDGE_DEPLOY_PROJECT-monitor"
events="${BRIDGE_DEPLOY_PROJECT}_telemetry"
isolated="${BRIDGE_DEPLOY_PROJECT}_default"
collector() { docker ps -aq --filter "label=com.docker.compose.project=$BRIDGE_TELEMETRY_PROJECT"; }
cleanup() {
  if [[ $? != 0 ]]; then docker logs --tail 80 "$app" >&2 || true; fi
  collector | xargs -r docker rm -fv >/dev/null 2>&1 || true
  docker rm -fv "$app" "$db" >/dev/null 2>&1 || true
  docker volume rm "$events" "${BRIDGE_TELEMETRY_PROJECT}_alloy" >/dev/null 2>&1 || true
  docker network rm "$isolated" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
  rm -rf -- "$work"
}
trap cleanup EXIT
mkdir -m 755 "$work/tls" "$work/frontend"
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=127.0.0.1 -addext subjectAltName=IP:127.0.0.1 \
  -out "$work/tls/fullchain.pem" -keyout "$work/tls/privkey.pem" 2>/dev/null
# The container runs with all capabilities dropped. Only this test's throwaway key is used.
chmod 644 "$work/tls/privkey.pem"
env -i "PATH=$PATH" BRIDGE_IMAGE="$image" BRIDGE_HAND_RECOGNITION_IMAGE=test MCP_PUBLIC_IP=127.0.0.1 \
  docker compose --env-file deploy/.env.example -f deploy/docker-compose.yml config --format json |
  python3 -c 'import json, sys
env = json.load(sys.stdin)["services"]["app"]["environment"]
for name, value in env.items():
    print(f"{name}={value}")' > "$work/app.env"
grep '^POSTGRES_\(DB\|USER\|PASSWORD\)=' "$work/app.env" > "$work/db.env"
docker network create "$network" >/dev/null
docker network create --internal "$isolated" >/dev/null
docker volume create "$events" >/dev/null
docker run -d --name "$db" --network "$network" --network-alias postgres --env-file "$work/db.env" \
  "${TEST_POSTGRES_IMAGE:-postgres:16-alpine}" >/dev/null
for attempt in {1..45}; do
  if docker exec "$db" sh -ec 'pg_isready -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' >/dev/null; then break; fi
  sleep 1
done
docker run -d --name "$app" --network "$network" -p 127.0.0.1::8443 --cap-drop ALL --read-only --tmpfs /tmp \
  --env-file "$work/app.env" -e WEB_TELEGRAM_ENABLED=false -v "$events:/var/log/bridge" --memory 320m \
  --label "com.docker.compose.project=$BRIDGE_DEPLOY_PROJECT" --label com.docker.compose.service=app \
  -v "$work/tls:/run/bridge-tls/127.0.0.1:ro" -v "$work/frontend:/app/frontend/dist:ro" "$image" >/dev/null
docker network connect --alias app "$isolated" "$app"
port=$(docker port "$app" 8443/tcp | cut -d: -f2)
export CURL_CA_BUNDLE="$work/tls/fullchain.pem"
base="https://127.0.0.1:$port"
for attempt in {1..90}; do
  [[ $(docker inspect --format '{{.State.Running}}' "$app") == true ]]
  if docker exec "$app" test -f /tmp/bridge-ready; then break; fi
  sleep 1
done
request() { curl --noproxy '*' -sS --max-time 10 "$@"; }
request -f "$base/.well-known/oauth-protected-resource" | grep -q 'https://127.0.0.1/mcp'
[[ $(request -o /dev/null -w '%{http_code}' -X POST "$base/mcp") == 401 ]]
[[ $(request -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' -d '{}' "$base/auth/telegram/start") == 400 ]]
[[ $(request -o /dev/null -w '%{http_code}' "$base/api/director/tournaments") == 403 ]]
request -f "$base/api/auth/session" | grep -q '"csrf'
[[ $(request -o /dev/null -w '%{http_code}' "$base/actuator/prometheus") == 403 ]]
docker exec "$app" bash -ec 'exec 3<>/dev/tcp/127.0.0.1/9091
  printf "GET /actuator/prometheus HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3
  grep -q bridge_rate_limited_total <&3'
export BRIDGE_DEPLOY_ROOT="$work" BRIDGE_HTTPS_PORT="$port"
revision=$(printf 'a%.0s' {1..40})
backend_id=$(printf 'b%.0s' {1..64})
release="$work/releases/$revision"
mkdir -p "$release" "$work/current"
cp deploy/publish-frontend.sh observability/config.alloy observability/production.yaml observability/containers.py "$release/"
cp deploy/.env.example "$work/.env"
echo "$backend_id" > "$work/current/backend.id"
tar -czf "$release/frontend.tar.gz" -C frontend/dist index.html favicon.svg assets

# Simulate the SSH input. The test Alloy has only an internal Docker network.
mkdir "$work/bin"
cat > "$work/bin/crontab" <<'SH'
#!/usr/bin/env bash
case "$1" in
  -l) cat "$BRIDGE_DEPLOY_ROOT/cron" ;;
  -) cat > "$BRIDGE_DEPLOY_ROOT/cron" ;;
  *) exit 1 ;;
esac
SH
chmod +x "$work/bin/crontab"
touch "$work/cron"
publish() {
  printf '%s\n' https://test.grafana.net/api/prom/push 1 https://test.grafana.net/loki/api/v1/push 2 "$1" |
    PATH="$work/bin:$PATH" bash deploy/deploy.sh "$revision" 127.0.0.1 frontend "$backend_id" --cloud
}
if publish invalid; then echo 'Invalid credentials accepted' >&2; exit 1; fi
[[ ! -e "$work/.env.observability" ]]
publish glc_test
[[ $(stat -c %a "$work/.env.observability") == 600 ]]
grep -qx 'GRAFANA_WRITE_TOKEN=glc_test' "$work/.env.observability"
grep -q bridge_container_bytes "$work/observability/stats/containers.prom"
alloy=$(collector)
[[ -n "$alloy" && $(docker inspect --format '{{.State.Running}}' "$alloy") == true ]]
request -f "$base/login" | cmp - frontend/dist/index.html

# A second React build must become visible in the running process, without losing the previous bundle.
cp -R frontend/dist "$work/next"
original=$(grep -oE '/assets/index-[A-Za-z0-9_-]+\.js' "$work/next/index.html")
sed -i "s|$original|/assets/test.js|" "$work/next/index.html"
rm -- "$work/next$original"
echo '// next' > "$work/next/assets/test.js"
tar -czf "$release/frontend.tar.gz" -C "$work/next" index.html favicon.svg assets
if bash deploy/deploy.sh "$revision" 127.0.0.1 frontend "$(printf 'c%.0s' {1..64})"; then
  echo 'A mismatched backend was accepted' >&2
  exit 1
fi
request -f "$base/" | cmp - frontend/dist/index.html
publish glc_test
[[ $(collector) == "$alloy" && $(grep -c 'containers.py' "$work/cron") == 1 ]]
[[ $(docker inspect --format '{{.RestartCount}}' "$app") == 0 ]]
request -f "$base/" | cmp - "$work/next/index.html"
request -f "$base/assets/test.js" | cmp - "$work/next/assets/test.js"
request -f "$base$original" | cmp - "frontend/dist$original"
[[ "$(<"$work/frontend.revision")" == "$revision" && ! -e "$work/backups" ]]
echo 'HTTPS, MCP, REST, Alloy and in-place React updates verified.'
