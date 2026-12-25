#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
mode=${1:-web}
env_file=.env.observability
if [[ ! -e "$env_file" ]]; then
    install -m 600 observability/.env.example "$env_file"
fi
chmod 600 "$env_file"
if ! grep -q '^LOCAL_GRAFANA_PASSWORD=.' "$env_file"; then
    python3 - "$env_file" <<'PY'
from pathlib import Path
import secrets, sys
p = Path(sys.argv[1])
lines = [line for line in p.read_text().splitlines() if not line.startswith("LOCAL_GRAFANA_PASSWORD=")]
p.write_text("\n".join(lines + ["LOCAL_GRAFANA_PASSWORD=" + secrets.token_urlsafe(27)]) + "\n")
PY
fi
export OBS_LOG_DIR="$PWD/.tmp/observability"
mkdir -p "$OBS_LOG_DIR" .tmp/bridge-stats .tmp/bridge-lab-stats
export WEB_PORT OBS_PORT
for variable in WEB_PORT OBS_PORT; do
    for source in .env .env.web; do
        if [[ -f "$source" ]]; then
            value=$(sed -n "s/^${variable}=\\([0-9]\\+\\)$/\\1/p" "$source" | tail -1)
            if [[ -n "$value" ]]; then printf -v "$variable" '%s' "$value"; fi
        fi
    done
done
compose=(docker compose --env-file "$env_file" -f observability/compose.yaml)
lab=("${compose[@]}" -f observability/lab.yaml)
cloud=("${compose[@]}" -p bridge-cloud-dev)
case "$mode" in
    stop)
        "${lab[@]}" down
        ALLOY_PORT=12347 "${cloud[@]}" down
        exit ;;
    cloud)
        python3 -B observability/discover.py
        for key in GRAFANA_METRICS_URL GRAFANA_METRICS_USER GRAFANA_LOGS_URL GRAFANA_LOGS_USER GRAFANA_WRITE_TOKEN; do
            grep -q "^${key}=." "$env_file" || { echo "Заполните $key в $env_file" >&2; exit 1; }
        done
        python3 -B observability/provision.py --cloud
        ALLOY_PORT=12347 "${cloud[@]}" up -d --force-recreate alloy
        ;;
    web|local|antibot|load)
        # A local lab must never send its measurements to the cloud.
        export GRAFANA_WRITE_TOKEN=local GRAFANA_METRICS_USER=local GRAFANA_LOGS_USER=local
        export GRAFANA_METRICS_URL=http://127.0.0.1:19090/api/v1/write GRAFANA_LOGS_URL=http://127.0.0.1:13100/loki/api/v1/push
        "${compose[@]}" up -d --force-recreate alloy
        "${compose[@]}" up -d grafana prometheus loki
        python3 -B observability/provision.py
        environment=dev
        if [[ "$mode" == antibot || "$mode" == load ]]; then environment=lab; fi
        echo "Grafana: http://127.0.0.1:3300/d/bridge-operations/overview?var-environment=$environment — admin, LOCAL_GRAFANA_PASSWORD в .env.observability"
        if [[ "$mode" == local ]]; then exit; fi ;;
    *) echo 'Usage: observability.sh [web|cloud|local|antibot|load|stop]' >&2; exit 2 ;;
esac
if [[ "$mode" == web || "$mode" == cloud ]]; then
    export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:+$SPRING_PROFILES_ACTIVE,}observability"
    while true; do
        python3 -B observability/containers.py bridgetournament-dev .tmp/bridge-stats || true
        sleep 60
    done &
    sampler=$!
    stop_sampling() {
        kill "$sampler" 2>/dev/null || true
        if [[ "$mode" == cloud ]]; then ALLOY_PORT=12347 "${cloud[@]}" stop alloy; fi
    }
    trap stop_sampling EXIT
    bash scripts/run-web.sh --lan
    exit
fi
./gradlew bootVpsJar buildFrontend
# Remove only the previous throwaway app and tmpfs database; the dashboards keep their history.
"${lab[@]}" rm -sf lab-alloy lab-app lab-db
cleanup_lab() {
    "${lab[@]}" rm -sf lab-alloy lab-app lab-db
}
trap cleanup_lab EXIT
"${lab[@]}" up -d --wait --wait-timeout 135 lab-app lab-alloy
python3 -B observability/containers.py bridge-observability .tmp/bridge-lab-stats || true
echo 'Собираю исходные метрики перед проверкой…'
sleep 32
"${lab[@]}" run --rm --no-deps k6 run "/tests/$mode.js"
python3 -B observability/containers.py bridge-observability .tmp/bridge-lab-stats || true
echo 'Ожидаю сбора метрик и проверки правил Grafana…'
sleep 100
