# Database Failover Runbook

## PostgreSQL Health Check

```bash
# Check active connections
kubectl exec -it postgres-0 -n finops -- \
  psql -U finops -c "SELECT count(*) FROM pg_stat_activity;"

# Check replication status (Multi-AZ)
kubectl exec -it postgres-0 -n finops -- \
  psql -U finops -c "SELECT * FROM pg_stat_replication;"

# Check for long-running queries (> 30s)
kubectl exec -it postgres-0 -n finops -- \
  psql -U finops -c "SELECT pid, now() - pg_stat_activity.query_start AS duration, query
    FROM pg_stat_activity WHERE state != 'idle' AND now() - pg_stat_activity.query_start > interval '30 seconds';"
```

## Liquibase Lock Recovery

**Symptom:** Services stuck on startup with "Waiting for changelog lock"

```sql
-- Emergency: Release stale Liquibase lock
UPDATE DATABASECHANGELOGLOCK
SET LOCKED = FALSE, LOCKGRANTED = NULL, LOCKEDBY = NULL
WHERE ID = 1;
```

> ⚠️ Only run this if you've confirmed no other migration is actively running.

## Connection Pool Exhaustion

**Symptom:** `finops-worker-pool - Connection is not available, request timed out`, alert [DatabasePoolExhausted](alerts.md#databasepoolexhausted)

```bash
# Check HikariCP metrics
curl -s http://reconciliation-worker:8081/actuator/prometheus | grep hikaricp_connections

# If max connections hit, check for leaked connections
kubectl exec -it postgres-0 -n finops -- \
  psql -U finops -c "SELECT * FROM pg_stat_activity WHERE state = 'idle in transaction';"
```

### Recovery:
1. Kill idle-in-transaction sessions: `SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE state = 'idle in transaction' AND query_start < now() - interval '5 minutes';`
2. Restart affected service: `kubectl rollout restart deployment/reconciliation-worker -n finops`
3. Review `spring.datasource.hikari.maximum-pool-size` in `application.yml`

## AWS RDS Failover (Production)

| Scenario | Action |
|----------|--------|
| Primary instance failure | RDS auto-promotes standby within ~60s. Application reconnects via DNS. |
| AZ-level outage | Multi-AZ standby takes over. No data loss (synchronous replication). |
| Manual failover | `aws rds reboot-db-instance --db-instance-identifier finops-db --force-failover` |

### Post-Failover Checklist:
1. Verify Liquibase lock is released
2. Confirm all service pods reconnected (check HikariCP active connections)
3. Verify Outbox Relay resumed publishing
4. Check for any stuck Temporal workflows
