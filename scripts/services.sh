#!/bin/bash
# Runs the four Java services in the background: scripts/services.sh start|stop
# Needs "make up build" before. Logs are in logs/. Settings from .env, if there is one, like Docker Compose does it.
set -euo pipefail
cd "$(dirname "$0")/.."

services=(api-gateway:8080 reconciliation-worker:8081 notification-service:8082 audit-service:8083)
mkdir -p logs

stop() {
    for service in "${services[@]}"; do
        pid="logs/${service%%:*}.pid"
        if [ -f "$pid" ]; then
            kill "$(cat "$pid")" 2>/dev/null || true
            rm "$pid"
        fi
    done
}

start() {
    stop
    if [ -f .env ]; then
        set -a
        # shellcheck source=.env.example
        . ./.env
        set +a
    fi
    for service in "${services[@]}"; do
        name=${service%%:*}
        nohup java -Xmx768m -jar "$name"/target/"$name"-*-SNAPSHOT.jar > "logs/$name.log" 2>&1 &
        echo $! > "logs/$name.pid"
    done
    for service in "${services[@]}"; do
        for _ in $(seq 90); do
            curl -sf "localhost:${service##*:}/actuator/health/readiness" > /dev/null && continue 2
            sleep 1
        done
        echo "${service%%:*} did not start, see logs/${service%%:*}.log" >&2
        exit 1
    done
    echo "All services are running"
}

case "${1:-}" in
    start) start ;;
    stop) stop ;;
    *) echo "Usage: $0 start|stop" >&2; exit 2 ;;
esac
