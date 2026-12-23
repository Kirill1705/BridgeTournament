#!/usr/bin/env bash
set -eo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

set -a
source "${WEB_ENV_FILE:-./.env}"
if [[ -f .env.web ]]; then
    source .env.web
fi
set +a

if [[ -n "${TELEGRAM_BOT_TOKEN:-}" && "$TELEGRAM_BOT_TOKEN" != replace_with_* ]]; then
    export WEB_TELEGRAM_ENABLED="${WEB_TELEGRAM_ENABLED:-true}"
fi
compose=(docker compose --env-file "${WEB_ENV_FILE:-./.env}" -p bridgetournament-dev)
if [[ "${POSTGRES_HOST:-}" == localhost || "${POSTGRES_HOST:-}" == 127.0.0.1 ]]; then
    if ! (exec 3<>"/dev/tcp/$POSTGRES_HOST/$POSTGRES_PORT") 2>/dev/null; then
        "${compose[@]}" up -d --wait postgres
    fi
fi

recognition_port="${HAND_RECOGNITION_PORT:-8080}"
local_recognition_url="http://127.0.0.1:$recognition_port/recognize"
export HAND_RECOGNITION_URL="${HAND_RECOGNITION_URL-$local_recognition_url}"
if [[ "$HAND_RECOGNITION_URL" == "$local_recognition_url" || "$HAND_RECOGNITION_URL" == "http://localhost:$recognition_port/recognize" ]]; then
    echo "Проверяю готовность распознавания карт на порту $recognition_port…"
    if ! "${compose[@]}" --profile hand-recognition up -d --wait --wait-timeout 60 hand-recognition; then
        echo "Не удалось запустить распознавание фото. Сайт продолжит запуск, карты можно ввести вручную." >&2
    fi
fi

echo "Когда Spring Boot запустится, откройте http://127.0.0.1:${WEB_PORT:-8083}/"
exec ./gradlew bootRunWeb "$@"
