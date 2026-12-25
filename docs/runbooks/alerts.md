# What to do when an alert fires

Every alert in Slack links to its section here. The commands are for Docker Compose. In Kubernetes:

| | |
|---|---|
| Log | `kubectl -n finops logs -l app=<service> --tail 200` |
| Restart | `kubectl -n finops delete pod -l app=<service>`, new ones start by themselves |
| Change something | in Git. Argo CD reverts what is changed by hand |

Grafana is at <https://grafana.finops.localhost:8443> and the workflows are at <https://temporal.finops.localhost:8443>. `k8s/cluster.sh passwords` shows the passwords.

**A pod does not start and says `CreateContainerConfigError`:** settings that it refers to are missing. Put the old settings back into the files and publish them (`k8s/cluster.sh publish`). In a test, a review that hung
because of this was completed 71 seconds later.

**A machine is gone** (`kubectl get nodes`): the rest goes on by itself. Bring it back, and do not restart another one before the file storage has repaired its disks. It survives one machine, not two.
A job looks for files with missing copies every 10 minutes and repairs them. To do it at once:

```bash
kubectl exec -n finops minio-0 -- sh -c 'mc alias set here http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"; mc admin heal --recursive here'
```

Many answers with 503 mean that a part is away. A 403 means that somebody really has no right.

There the worker has two parts: `reconciliation-api` answers people and reads messages from Kafka, `reconciliation-worker` runs the imports and reconciliations.

Start with the [overview](http://localhost:3000/d/finops-overview). From there: error in the
[services](http://localhost:3000/d/finops-services), then *Explore → Loki*
(`{service_name="reconciliation-worker"} | level="ERROR"`), and from a log line to its trace.

## ServiceDown

Prometheus could not reach the service for 2 minutes.

In Kubernetes this alert only sees pods that exist and do not answer. If a service has no pod at all, nothing fires. `kubectl -n finops get pods` shows how many there are.

1. Is it running? `docker ps`, or `cat logs/<service>.pid` with `make services`.
2. Why did it stop? The last lines of its log. *OutOfMemory*: see [HighMemoryUsage](#highmemoryusage).
3. Start it again. Nothing is lost: imports and runs continue where they were, and messages wait in Kafka.

## HighErrorRate

More than 5% of the requests to one service fail with a 5xx.

1. Which endpoint? *Services → Failed requests per second*.
2. All of them: usually the database, Kafka or Keycloak is gone. `docker ps -a` shows which one, and the log of the service names it.
3. One endpoint, since a deployment: go back to the version before.

## HighLatencyP99

1. *Services → Requests waiting for a database connection* above 0: see [DatabasePoolExhausted](#databasepoolexhausted).
2. Otherwise open a slow trace: *Explore → Tempo*, `{ duration > 2s }`. The longest span is the reason.

## HighMemoryUsage

The heap stays above 90% after a garbage collection.

1. Is a very large file being imported? Then it goes away by itself.
2. If it only ever grows, it is a leak. Before the restart, save a heap dump:
   `jcmd $(cat logs/<service>.pid) GC.heap_dump /tmp/heap.hprof`.

## DatabasePoolExhausted

All connections are in use and requests wait.

1. Who holds them?

   ```sql
   SELECT pid, state, now() - xact_start AS since, left(query, 100) FROM pg_stat_activity
   WHERE datname = 'finops' ORDER BY since DESC NULLS LAST LIMIT 10;
   ```
2. `idle in transaction` for minutes: code waits for something else inside a transaction. End it with
   `SELECT pg_terminate_backend(<pid>)` and repair the code.
3. Many short queries: more workers than connections. `spring.datasource.hikari.maximum-pool-size`.

## DatabaseDown

See [database failover](database-failover.md). The services connect again by themselves.

## DatabaseLogPilesUp

The database keeps more than 4 GB of its log (`pg_wal`), normal is at most 2. In the cluster it keeps every file until the archive has it. When the disk is full, the database stops.
**Never delete files in `pg_wal` by hand.** That breaks the database.

1. Does archiving fail? Run this twice, a minute apart, on the pod with the role `primary` ([how](database-failover.md#in-kubernetes)):

   ```sql
   SELECT archived_count, failed_count, last_failed_wal, last_failed_time FROM pg_stat_archiver;
   ```
   ```sql
   SELECT count(*) FROM pg_ls_archive_statusdir() WHERE name LIKE '%.ready';
   ```
2. `failed_count` grows: the file storage does not answer or is full, see [StorageAlmostFull](#storagealmostfull). Archiving goes on by itself as soon as it works again.
3. It does not grow, but files are waiting: the archive works and is slower than the log. It catches up when the large reconciliation has ended. Start no other large one until then.
4. The disk is nearly full: in AWS make the volume larger (`storage` in `k8s/overlays/aws/finops/kustomization.yaml`). In the local cluster it is the disk of your computer, so free some space there.

## DatabaseCopyMissing

For 15 minutes one of the three copies of the database in the cluster has not followed the main one. Nothing is lost and everything works, but if another copy fails now,
nothing can be written any more.

1. Is its machine or its pod away? `kubectl -n finops get pods -l cnpg.io/cluster=postgres -o wide`. A copy comes back by itself when its machine does.
2. All pods run, but one is not ready: the operator may have locked it. That happens when a copy has read the end of the old main copy's log from the archive after another
   copy had already taken over. What it read there was never confirmed to anybody, but it can no longer follow:

   ```bash
   kubectl -n finops get cluster postgres -o jsonpath='{.status.divergedInstances}'
   ```
3. If a copy is named there, build it again. It gets its data from the main one, here in 36 seconds. **Never do this with the main copy** (`kubectl -n finops get cluster postgres` shows it):

   ```bash
   kubectl -n finops delete pvc postgres-3 --wait=false
   ```
   ```bash
   kubectl -n finops delete pod postgres-3
   ```

The operator leaves this step to a person on purpose ([release notes](https://cloudnative-pg.io/docs/devel/release_notes/v1.31/)), because the copy is the only place that still has
those last changes. We have seen it once, when the main copy was killed in the middle of an import (`chaos/run.py postgres`).

## StorageAlmostFull

New uploads are refused before long, with *507* if the disk is full or *400* if the bucket has reached its limit. Files that are being processed are not affected.

1. How much is left? `docker exec finops-minio df -h /data`, in a local cluster `kubectl -n finops exec minio-0 -- df -h /data`, also for `minio-1` and
   `minio-2`. In AWS the files are in S3, which does not fill up.
2. Make the volume larger. Do not delete files of the bucket `finops-audit`: they have to be kept for seven years and are locked.
3. The uploaded files in `finops-batches` are only needed to import them again. How long they are kept is a decision of the business.

## DeadLetterEvents

A message failed five times for a reason of its own and was put aside, so that the ones behind it can go on. A database, Redis or Temporal that is away does not cause this:
then the consumers wait.

1. The reason is in the header `kafka_dlt-exception-message`:

   ```bash
   docker exec finops-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
     --topic <topic>-dlt --from-beginning --max-messages 5 --formatter-property print.headers=true
   ```
2. Repair the cause and send it again: [Kafka recovery](kafka-recovery.md). The worker and the audit log ignore what they already know. A notification comes a second time.

## OutboxBacklog

Events are stored but do not reach Kafka. No data is lost, but audit log and notifications are late.

1. Is Kafka running? `docker ps`.
2. `SELECT topic, count(*), max(retry_count), max(last_error) FROM outbox_events GROUP BY topic;`
   Only one topic: it is missing or broken. The events of the others go on.

## OutboxStuck

One event has been waiting for more than 15 minutes.

1. Which one, and why?

   ```sql
   SELECT id, topic, retry_count, last_error, length(payload::text), now() - created_at FROM outbox_events ORDER BY created_at LIMIT 5;
   ```
2. The error says that the message is too large: it will never fit into Kafka, whose limit is 1 MB. The others go on. The change itself is in the database, but this event is missing in
   the audit log or did not reach a reader. Find out what made it so large.
3. Kafka or the topic is away: it is sent by itself as soon as that works again.

## KafkaConsumerLag

1. *Kafka → Messages read per second* is 0: the consumer hangs or has stopped. Restart the service.
2. It reads, but too slowly: start another instance. A topic with 3 partitions can use 3.

## ReconciliationFailing

More than 3 imports or runs failed within an hour, and not because of the files.

1. <http://localhost:8088>, status *Failed*: the error is in the last event of the workflow.
2. The same id in Loki shows the log lines and the trace.
3. After the repair, upload the file again or start the run again.

## ImportsStuck

A file has been importing for more than 15 minutes.

1. Is the workflow running? <http://localhost:8088>, search `import-<id of the file>`.
2. No workflow: the message is still in Kafka, see [KafkaConsumerLag](#kafkaconsumerlag).
3. *Pending activity* with many attempts: its last error says why. A scan of 100 pages can need 10 minutes.

## LanguageModelUnreachable

Reconciliation works without it. The items it would have looked at stay open.

1. `curl localhost:11434/api/tags` shows whether Ollama is running and has the model.
2. If it is slow and not gone: *Overview → Median time per question*.
3. It is there and fast: the log line of the worker names the real reason behind the colon.

## Error budgets

An SLO allows a number of errors in 30 days. This alert fires when they are being used up too fast, also if no
single moment looked alarming: *critical* means that the budget would be gone in 2 days, *warning* in 10.

1. [SLO dashboard](http://localhost:3000/d/finops-slo): since when, and how much is left?
2. Find the reason as in [HighErrorRate](#higherrorrate), [HighLatencyP99](#highlatencyp99) or
   [ReconciliationFailing](#reconciliationfailing).
3. If the budget is used up, reliability comes before new features until it recovers.
