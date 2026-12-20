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
if [[ "${POSTGRES_HOST:-}" == localhost || "${POSTGRES_HOST:-}" == 127.0.0.1 ]]; then
    if ! (exec 3<>"/dev/tcp/$POSTGRES_HOST/$POSTGRES_PORT") 2>/dev/null; then
        docker compose --env-file "${WEB_ENV_FILE:-./.env}" -p bridgetournament-dev up -d --wait postgres
    fi
fi
echo "Когда Spring Boot запустится, откройте http://127.0.0.1:${WEB_PORT:-8083}/"
exec ./gradlew bootRunWeb "$@"
