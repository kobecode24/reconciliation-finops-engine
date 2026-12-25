# The database is gone

The commands are for Docker Compose. For Kubernetes see [below](#in-kubernetes).

## What happens by itself

The services try again until it is back. Imports and runs go on where they were, for about ten minutes; after that they are marked as failed and have to be started again.
A run that waits for a review or sends reminders waits as long as it takes.
A connection that gets no answer is given up after 60 seconds. Messages in Kafka wait until it is back, without a limit and without ending up as dead letters.

Docker Compose has one database and no backup: if its volume is lost, the data is gone.

## Is it running?

```bash
docker exec finops-postgres pg_isready -U finops -d finops
```

```bash
docker logs --tail 50 finops-postgres
```

*No space left on device* is the usual reason why it does not start: make the volume larger, never delete files in it by hand.

## A service does not start: "Waiting for changelog lock"

A service was killed during its migration and left the lock behind. First make sure that no other one is migrating, then:

```bash
docker exec finops-postgres psql -U finops -c "UPDATE databasechangeloglock SET locked = false, lockgranted = NULL, lockedby = NULL WHERE id = 1"
```

The worker and the audit service share this lock. The row 1000 belongs to Keycloak, which uses the same database in Docker Compose.

## After it is back

1. Are the services connected again? There should be connections of the user `finops_app`:

   ```bash
   docker exec finops-postgres psql -U finops -c "SELECT usename, count(*) FROM pg_stat_activity WHERE datname = 'finops' GROUP BY usename"
   ```
2. Do the events go out again? This number has to fall to 0:

   ```bash
   docker exec finops-postgres psql -U finops -c "SELECT count(*) FROM outbox_events"
   ```
3. Did something give up in the meantime? `SELECT file_name, error_message FROM reconciliation_batches WHERE status = 'FAILED'`. Upload these files again.
4. Is the audit log complete? *Audit* in the dashboard, **Check integrity**.

No free connections although the database is running: [DatabasePoolExhausted](alerts.md#databasepoolexhausted).

## In Kubernetes

CloudNativePG runs three copies, `postgres-1` to `postgres-3`, each in another zone. The services write to the address `postgres-rw`, which always leads to the current main copy.

If the main copy is lost, the operator makes another one the main copy. A change counts once it is on two of the three, so nothing confirmed is lost. Measured: another copy takes over
23 seconds after the database is killed, and 95 seconds after its machine is switched off ([chaos report](../chaos-report.md)). With only one copy left, nothing can be written until a
second one is back.

Which one is the main copy, and are all three healthy?

```bash
kubectl -n finops get cluster postgres
```

```bash
kubectl -n finops get pods -l cnpg.io/cluster=postgres -L cnpg.io/instanceRole
```

Nobody takes over? The operator decides that, so look whether it runs:

```bash
kubectl -n cnpg-system get pods -o wide
```

For the SQL above, use the pod with the role `primary`, for example:

```bash
kubectl -n finops exec -c postgres postgres-1 -- psql finops -c "SELECT count(*) FROM outbox_events"
```

**Backups** go to the bucket `finops-backups` through the Barman Cloud plugin: a full copy every night at 2:00 UTC, and all changes in between. They are kept for 14 days. When was the last one?

```bash
kubectl -n finops get backups
```

`k8s/prove.py restore` deletes a small table, restores the database as it was a moment before into a second cluster, and compares. Measured: 800,004 transactions, ready after 125 seconds.
The definitions it uses, also the network rules that the second cluster needs, are at the end of that file and are a good start in an emergency.

**If the archive falls behind**, the log of the database grows until the disk is full, and then the database stops. The alert [DatabaseLogPilesUp](alerts.md#databaselogpilesup) fires before that. This is how
many files are waiting; it should be close to 0:

```bash
kubectl -n finops exec -c postgres postgres-1 -- psql -tAc "SELECT count(*) FROM pg_ls_archive_statusdir() WHERE name LIKE '%.ready'"
```

A backup is never restored over the running database. Create a new cluster from it (`bootstrap.recovery`), check it, and then let the services use that one:
[CloudNativePG: recovery](https://cloudnative-pg.io/docs/1.25/recovery/).
