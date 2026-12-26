#!/bin/bash
# Waits until every living pod of Temporal has a fresh sign of life in the database. Why: see temporal.yaml
# Alive are those that Kubernetes would send calls to. Linux gives up a connection to a dead machine after about 15
# minutes, so whoever shows no sign after 20 is broken. Then this one starts without it
addresses() { getent ahostsv4 "$1" | awk '{ print $1 }' | sort -u; }

sure=0
until [ "$SECONDS" -gt 1200 ]; do
    # First this question, it always has an answer. If the name service only comes back between the two questions, an
    # empty answer to the other one would mean "nobody else is there". So the good answer has to come three times in a row
    if [ -z "$(addresses temporal)" ]; then
        sure=0
        echo "the name service does not answer"
    else
        others=$(addresses temporal-members | grep -vxF "$MY_ADDRESS")
        if seen=$(psql -tAc "SELECT DISTINCT rpc_address FROM cluster_membership
                             WHERE last_heartbeat > now() AT TIME ZONE 'UTC' - interval '15 seconds'"); then
            missing=$(grep -vxF -e "${seen:-nobody}" <<< "$others")
            if [ -z "$missing" ]; then
                sure=$((sure + 1))
                [ "$sure" -ge 3 ] && echo "others: ${others:-none}" && exit 0
            else
                sure=0
                echo "no fresh sign of life yet of ${missing//$'\n'/ }"
            fi
        else
            sure=0
        fi
    fi
    sleep 2
done
echo "starting anyway"
