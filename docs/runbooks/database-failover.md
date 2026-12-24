# The database is gone

The commands are for Docker Compose; in Kubernetes put `kubectl -n finops exec` and the name of the PostgreSQL pod in front instead of `docker exec finops-postgres`.

## What happens by itself

The services try again until it is back. Imports and runs go on where they were, for about ten minutes; after that they are marked as failed and have to be started again.
A connection that gets no answer is given up after 60 seconds. In the [chaos test](../chaos-report.md) everything was finished 146 seconds after the database was killed, with nothing lost.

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

The worker and the audit service share this lock. The row 1000 belongs to Keycloak, which keeps its data in the same database.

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
