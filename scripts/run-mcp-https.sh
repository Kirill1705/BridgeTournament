#!/usr/bin/env bash
set -eo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
set -a
source "${MCP_HTTPS_ENV_FILE:-./.env}"
set +a

tls_directory="$PWD/.local/mcp-tls"
if [[ ! -d "$tls_directory" ]]; then
    umask 077
    mkdir -p -- "$PWD/.local"
    working_directory=$(mktemp -d "$PWD/.local/.mcp-tls.XXXXXX")
    trap 'rm -rf -- "$working_directory"' EXIT
    generated="$working_directory/mcp-tls"
    mkdir -- "$generated"

    openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 366 \
        -subj '/CN=BridgeTournament Local MCP CA' -addext 'basicConstraints=critical,CA:TRUE,pathlen:0' \
        -addext 'keyUsage=critical,keyCertSign,cRLSign' \
        -keyout "$working_directory/ca.key" -out "$generated/ca.pem"
    openssl req -new -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
        -subj '/CN=localhost' -keyout "$generated/privkey.pem" -out "$working_directory/server.csr"
    openssl x509 -req -in "$working_directory/server.csr" -CA "$generated/ca.pem" \
        -CAkey "$working_directory/ca.key" -days 365 -out "$generated/fullchain.pem" \
        -extfile <(cat <<'EOF'
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature
extendedKeyUsage=serverAuth
subjectAltName=IP:127.0.0.1,DNS:localhost
EOF
        )
    mv -T -- "$generated" "$tls_directory"
    rm -rf -- "$working_directory"
    trap - EXIT
fi

openssl verify -CAfile "$tls_directory/ca.pem" -purpose sslserver -verify_ip 127.0.0.1 \
    "$tls_directory/fullchain.pem" >/dev/null

export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:+${SPRING_PROFILES_ACTIVE},}mcp-https"
export MCP_BIND_ADDRESS=127.0.0.1
export MCP_PORT="${MCP_HTTPS_PORT:-8443}"
export MCP_ISSUER="https://$MCP_BIND_ADDRESS:$MCP_PORT"
export MCP_TLS_DIRECTORY="$tls_directory"
export MCP_SECURE_COOKIE=true

printf 'MCP: %s/mcp\nTLS CA: %s/ca.pem\n' "$MCP_ISSUER" "$MCP_TLS_DIRECTORY"
exec ./gradlew bootRunMcp "$@"
