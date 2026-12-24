# Kafka recovery

Messages can be sent again without harm to the data: the worker and the audit log ignore what they already know. Notifications are the exception, they come a second time. The commands are for Docker Compose;
in Kubernetes put `kubectl -n finops exec finops-broker-0 --` in front instead of `docker exec finops-kafka`. Other pods reach Kafka at `finops-kafka-bootstrap:9092`.

| Consumer group | Reads | Service |
|---|---|---|
| `reconciliation-group` | `finops.batch.ingestion`, `finops.run.requests`, `synthesis.files.generated` | reconciliation-worker, in Kubernetes `reconciliation-api` |
| `audit-group` | `finops.audit.events` | audit-service |
| `notification-websocket`, `notification-email`, `notification-slack` | `finops.notification.events` | notification-service |

## How far behind are the consumers?

```bash
docker exec finops-kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --all-groups
```

`LAG` grows and `CONSUMER-ID` is empty: the service is not running. It grows with a consumer: too slow, start another instance.

## Send dead letters again

While the database, Redis or Temporal is away, consumers wait and try again, however long it takes. So after such a failure there is nothing to do here.

A message that failed five times for a reason of its own is in `<topic>-dlt`. After the cause is repaired, copy them back:

```bash
docker exec finops-kafka bash -c '
  T=finops.audit.events; B="--bootstrap-server localhost:9092"; cd /opt/kafka/bin
  ./kafka-console-consumer.sh $B --topic $T-dlt --group replay --from-beginning --timeout-ms 20000 \
      --formatter-property print.key=true --formatter-property "key.separator=|" \
  | ./kafka-console-producer.sh $B --topic $T --reader-property parse.key=true --reader-property "key.separator=|"'
```

It ends with a `TimeoutException` after 20 seconds without a message, which is normal; the line below says how many were copied.
For `finops.notification.events` this sends each message to all channels again, browser, mail and Slack, also to those where it had worked.

The group `replay` remembers what was copied, so running it twice copies nothing twice.

## A broker is gone

With three brokers nothing happens: two still have every message, and producers go on. When it is back, check that it has
caught up (no output means yes):

```bash
docker exec finops-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --describe --under-replicated-partitions
```

With a single broker (Docker Compose), events wait in the outbox until it is back. Uploads fail in the meantime, and the user
can repeat them.

## All data is gone

Start Kafka empty; the services create their topics when they start. Then

- files that were uploaded but not processed have to be uploaded again: `SELECT file_name FROM reconciliation_batches WHERE status = 'PENDING'`
- events that were read before are safe in the databases, events that were not sent yet are in `outbox_events`.
