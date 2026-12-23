#!/usr/bin/env bash
# Exercise the packaged app, its actual Compose settings and HTTPS without a Telegram connection.
set -euo pipefail
image=${1:?Pass the application image}
work=$(mktemp -d)
network="bridge-test-${work##*/}"
db="$network-db"
app="$network-app"
cleanup() {
  if [[ $? != 0 ]]; then docker logs --tail 80 "$app" >&2 || true; fi
  docker rm -fv "$app" "$db" >/dev/null 2>&1 || true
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
docker run -d --name "$db" --network "$network" --network-alias postgres --env-file "$work/db.env" \
  "${TEST_POSTGRES_IMAGE:-postgres:16-alpine}" >/dev/null
for attempt in {1..45}; do
  if docker exec "$db" sh -ec 'pg_isready -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' >/dev/null; then break; fi
  sleep 1
done
docker run -d --name "$app" --network "$network" -p 127.0.0.1::8443 --cap-drop ALL --read-only --tmpfs /tmp \
  --env-file "$work/app.env" -e WEB_TELEGRAM_ENABLED=false --memory 320m \
  -v "$work/tls:/run/bridge-tls/127.0.0.1:ro" -v "$work/frontend:/app/frontend/dist:ro" "$image" >/dev/null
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
export BRIDGE_DEPLOY_ROOT="$work" BRIDGE_HTTPS_PORT="$port"
revision=$(printf 'a%.0s' {1..40})
backend_id=$(printf 'b%.0s' {1..64})
release="$work/releases/$revision"
mkdir -p "$release" "$work/current"
cp deploy/publish-frontend.sh "$release/"
cp deploy/.env.example "$work/.env"
echo "$backend_id" > "$work/current/backend.id"
tar -czf "$release/frontend.tar.gz" -C frontend/dist index.html favicon.svg assets
bash deploy/deploy.sh "$revision" 127.0.0.1 frontend "$backend_id"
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
bash deploy/deploy.sh "$revision" 127.0.0.1 frontend "$backend_id"
request -f "$base/" | cmp - "$work/next/index.html"
request -f "$base/assets/test.js" | cmp - "$work/next/assets/test.js"
request -f "$base$original" | cmp - "frontend/dist$original"
[[ "$(<"$work/frontend.revision")" == "$revision" && ! -e "$work/backups" ]]
echo 'HTTPS, MCP, REST and in-place React updates verified.'
