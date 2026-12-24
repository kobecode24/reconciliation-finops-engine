#!/bin/sh
# Prepares Temporal: setup.sh schema creates or updates its tables, setup.sh namespace waits for the server and
# creates the namespace, and without an argument it does both. Can run any number of times.
set -eu
server=${TEMPORAL_ADDRESS:-temporal:7233}
export SQL_PASSWORD="${POSTGRES_PWD:-}"

sql() { temporal-sql-tool --plugin postgres12 --ep "$POSTGRES_SEEDS" -u "$POSTGRES_USER" -p "${DB_PORT:-5432}" "$@"; }

if [ "${1:-schema}" = schema ]; then
    until nc -z "$POSTGRES_SEEDS" "${DB_PORT:-5432}"; do sleep 2; done
    for part in temporal:temporal temporal_visibility:visibility; do
        database=${part%:*}
        sql --db "$database" create || echo "$database exists already"
        sql --db "$database" setup-schema -v 0.0
        sql --db "$database" update-schema -d "/etc/temporal/schema/postgresql/v12/${part#*:}/versioned"
    done
fi

if [ "${1:-namespace}" = namespace ]; then
    until temporal operator cluster health --address "$server" >/dev/null 2>&1; do sleep 2; done
    temporal operator namespace describe --address "$server" --namespace default >/dev/null 2>&1 ||
        temporal operator namespace create --address "$server" --namespace default --retention 30d
fi
echo "Temporal: ${1:-everything} is ready"
