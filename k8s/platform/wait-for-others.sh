# Waits until every living pod of Temporal has a fresh sign of life in the database. Why: see temporal.yaml
# Alive are those that Kubernetes would send calls to. After five minutes it starts anyway: better slow than nobody
addresses() { getent ahostsv4 "$1" | awk '{ print $1 }' | sort -u; }

until [ "$SECONDS" -gt 300 ]; do
    others=$(addresses temporal-members | grep -vxF "$MY_ADDRESS")
    if [ -z "$(addresses temporal)" ]; then # this one always has an address
        echo "the name service does not answer"
    elif seen=$(psql -tAc "SELECT DISTINCT rpc_address FROM cluster_membership
                           WHERE last_heartbeat > now() AT TIME ZONE 'UTC' - interval '15 seconds'"); then
        missing=$(grep -vxF -e "${seen:-nobody}" <<< "$others")
        [ -z "$missing" ] && echo "others:" ${others:-none} && exit 0
        echo "no fresh sign of life yet of" $missing
    fi
    sleep 2
done
echo "starting anyway"
