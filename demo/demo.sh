#!/bin/sh
# The demo. "make demo" and "make demo-down" call this script, the guide is README.md.
#
#   demo.sh up              starts it on this machine; AI=real uses the real language model
#   demo.sh down            removes it with its data
#   demo.sh record          asks the real model again and stores the answers in answers/answers.json
#   demo.sh server DOMAIN   starts the public demo on a server, or updates it
#   demo.sh server-down     removes the public demo
#   demo.sh reset           sets the public demo back to the sample data
#   demo.sh nightly         does that every night; runs in the container "reset"
set -eu
cd "$(dirname "$0")"

IMAGES="minio synthetic-api api-gateway reconciliation-worker audit-service notification-service dashboard"
# Not the certificates of Caddy and not the language model
DATA="finops-demo_postgres_data finops-demo_kafka_data finops-demo_minio_data finops-demo_realm finops-demo_complete"
PARTS=13
LOG=$(mktemp)
trap 'rm -f "$LOG"' EXIT

say() { printf '\n%s\n' "$*"; }
fail() { printf '\n%s\n' "$*" >&2; exit 1; }
quietly() { "$@" > "$LOG" 2>&1 || { tail -40 "$LOG" >&2; return 1; }; }

check_docker() {
    docker info > /dev/null 2>&1 || fail "Docker is not running, or you are not allowed to use it."
    version=$(docker compose version --short 2> /dev/null) || fail "Docker Compose is missing."
    [ "$(printf '%s\n' 2.24.4 "${version#v}" | sort -V | head -n 1)" = 2.24.4 ] \
        || fail "Docker Compose $version is too old. The demo needs 2.24.4 or newer."
    memory=$(($(docker info --format '{{.MemTotal}}') / 1000000))
    needed=5000
    [ "${AI:-}" != real ] || needed=10000
    [ "$memory" -gt "$needed" ] || fail "Docker has $memory MB of memory, this needs $needed. In Docker Desktop: Settings, Resources."
}

# One after the other: all builds together would need more memory than the demo itself
build() {
    say "Building the images. The first time takes some minutes, later it is a matter of seconds."
    number=0
    for image in $IMAGES; do
        number=$((number + 1))
        echo "  $number of 7: $image"
        quietly docker compose build "$image" || fail "The image of $image cannot be built."
    done
}

start() {
    say "Starting, about two minutes"
    docker compose up -d --no-build --wait --wait-timeout 600 dashboard > "$LOG" 2>&1 &
    process=$!
    shown=0
    while kill -0 $process 2> /dev/null; do
        sleep 2
        ready=$(docker compose ps --format '{{.Health}}' 2> /dev/null | grep -c '^healthy$' || true)
        if [ "$ready" -gt "$shown" ]; then
            echo "  $ready of $PARTS parts are ready"
            shown=$ready
        fi
    done
    wait $process || { tail -20 "$LOG" >&2; fail "The demo did not start. More: docker compose -p finops-demo logs"; }
}

load() {
    say "Loading the sample data through the API"
    docker compose run --rm --no-deps -T load 2> "$LOG" || { cat "$LOG" >&2; fail "The sample data could not be loaded."; }
}

remove_data() {
    for volume in $DATA; do
        docker volume rm -f "$volume" > /dev/null
    done
}

# "down -v" would also delete the language model and the certificates. "rm -v" takes only the nameless volumes
remove_containers() {
    docker compose --profile '*' rm -s -f -v
    docker compose --profile '*' down --remove-orphans
    remove_data
}

up() {
    [ ! -f .env ] || fail "This machine runs the public demo. Use: demo/demo.sh server"
    check_docker
    export ORIGIN="http://localhost:${DEMO_PORT:-8090}"
    if [ "${AI:-recorded}" = real ]; then
        export OLLAMA_BASE_URL=http://ollama:11434 AI_MODEL=gemma4:e2b-it-qat
        say "Downloading the language model, 4.3 GB the first time"
        docker compose --profile real-ai up --no-log-prefix --exit-code-from ollama-init ollama-init || fail "The model could not be downloaded."
        docker compose --profile real-ai up -d ollama
        PARTS=14
    fi
    build
    start
    load
    cat <<END

The demo is ready: $ORIGIN

  maker    maker123     uploads files, starts reconciliations, proposes matches
  checker  checker123   approves and signs off. Open a private window to be both at once
  auditor  auditor123   reads everything, also the audit log
  operator operator123  runs the platform: sees the page "System", but no payment
  admin    admin123     all of it, and changes the matching rules

  globex-maker / globex-maker123 belongs to another organization and sees nothing of the first one.

The suggestions of the AI are $([ "${AI:-recorded}" = real ] && echo "made by the model on this machine" || echo "recorded answers of the real model").
Stop it and delete its data: make demo-down
END
}

down() {
    [ ! -f .env ] || fail "This machine runs the public demo. To remove it: demo/demo.sh server-down"
    remove_containers
}

record() {
    [ ! -f .env ] || fail "Record on your own machine, not on the server."
    down
    RECORD_USER=$(id -u)
    export RECORD_USER RECORD_FROM=http://ollama:11434
    docker compose --profile real-ai up --no-log-prefix --exit-code-from ollama-init ollama-init || fail "The model could not be downloaded."
    docker compose --profile real-ai up -d ollama
    PARTS=14
    rm -f answers/answers.json
    build
    start
    load
    say "Recorded in demo/answers/answers.json. Check what changed: git diff demo/answers"
    down
}

secret() { head -c 24 /dev/urandom | base64 | tr -d '+/=\n'; }

server() {
    check_docker
    domain=${1:-}
    if [ ! -f .env ]; then
        [ -n "$domain" ] || fail "Which domain? For example: demo/demo.sh server demo.example.com"
        umask 077
        {
            echo "# Written by demo.sh server. Keep it secret"
            echo "COMPOSE_FILE=compose.yml:compose.server.yml"
            echo "REPOSITORY=$(cd .. && pwd)"
            echo "DOMAIN=$domain"
            echo "ORIGIN=https://$domain"
            echo "GUEST=guest"
            echo "RESET_AT=03:00"
            for name in POSTGRES_PASSWORD APP_DB_PASSWORD AI_DB_PASSWORD REDIS_PASSWORD MINIO_ROOT_PASSWORD \
                KC_ADMIN_PASSWORD KEYCLOAK_AUDIT_CLIENT_SECRET LOADER_SECRET ADMIN_PASSWORD MAKER_PASSWORD \
                CHECKER_PASSWORD GLOBEX_MAKER_PASSWORD GLOBEX_CHECKER_PASSWORD; do
                echo "$name=$(secret)"
            done
        } > .env
    elif [ -n "$domain" ] && ! grep -qx "DOMAIN=$domain" .env; then
        fail "demo/.env is for another domain. Remove the demo first: demo/demo.sh server-down"
    fi
    build
    quietly docker compose up -d --no-deps caddy || fail "Ports 80 and 443 must be free."
    reset
    quietly docker compose up -d --no-deps reset || fail "The nightly reset did not start."
    say "The demo is ready: $(sed -n 's/^ORIGIN=//p' .env)"
    echo "Visitors sign in as guest / guest. Your own users are maker, checker and admin, the passwords are in demo/.env."
}

reset() {
    [ -f .env ] || fail "Only the public demo is reset. On your own machine: make demo-down demo"
    began=$(date +%s)
    say "Removing everything but the certificates"
    # The containers "caddy" and "reset" go on running. Visitors see a note in the meantime
    parts=$(docker compose ps -a --services | grep -vxE 'caddy|reset' || true)
    # shellcheck disable=SC2086 # one name in each line, and each of them is a word
    [ -z "$parts" ] || quietly docker compose rm -s -f -v $parts
    remove_data
    start
    load
    docker volume create finops-demo_complete > /dev/null   # a note for "nightly"
    say "Reset at $(date -u '+%Y-%m-%d %H:%M') UTC, took $(($(date +%s) - began)) seconds"
}

nightly() {
    hour=${RESET_AT%:*} minute=${RESET_AT#*:}
    offset=$((${hour#0} * 3600 + ${minute#0} * 60))
    # The server was switched off during a reset
    docker volume inspect finops-demo_complete > /dev/null 2>&1 || "./$(basename "$0")" reset || true
    while true; do
        now=$(date +%s)
        next=$((now / 86400 * 86400 + offset))
        [ "$next" -gt "$now" ] || next=$((next + 86400))
        echo "Next reset in $((next - now)) seconds"
        sleep $((next - now))
        for attempt in 1 2 3; do
            "./$(basename "$0")" reset && break
            echo "Attempt $attempt failed"
            sleep 60
        done
    done
}

server_down() {
    [ -f .env ] || fail "There is no public demo on this machine."
    remove_containers
    rm .env
    say "Removed. The certificates are still in the volume finops-demo_caddy_data."
}

case "${1:-}" in
    up) up ;;
    down) down ;;
    record) record ;;
    server) server "${2:-}" ;;
    server-down) server_down ;;
    reset) reset ;;
    nightly) nightly ;;
    *) sed -n '2,/^set/s/^# \{0,1\}//p' "$0" >&2; exit 2 ;;
esac
