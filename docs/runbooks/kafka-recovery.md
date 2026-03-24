# Kafka Recovery Runbook

## Consumer Lag Recovery

### Diagnosis
```bash
# Check consumer group lag
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group finops-reconciliation

# Check for stuck consumers
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group finops-reconciliation --members
```

### Recovery Actions

| Lag Level | Action |
|-----------|--------|
| < 1,000 | Normal — processing will catch up |
| 1,000 – 10,000 | Scale workers: `kubectl scale deployment/reconciliation-worker --replicas=5 -n finops` |
| > 10,000 | Investigate processing bottleneck: check DB connections, MinIO availability |
| Infinite (no consumer) | Consumer group crashed — restart: `kubectl rollout restart deployment/reconciliation-worker -n finops` |

## Topic Recovery

### Recreate DLQ Messages
```bash
# List messages in dead letter queue
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic finops.dlq.batch-ingestion --from-beginning --max-messages 10

# Replay DLQ messages back to main topic
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic finops.dlq.batch-ingestion --from-beginning | \
  kafka-console-producer.sh --bootstrap-server localhost:9092 \
  --topic finops.batch.ingestion
```

### Reset Consumer Offset (Emergency Only)
```bash
# ⚠️ WARNING: This will reprocess all messages from the beginning
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --group finops-reconciliation --topic finops.batch.ingestion \
  --reset-offsets --to-earliest --execute
```

## Broker Recovery

| Scenario | Recovery |
|----------|----------|
| Single broker down | Kafka self-heals via replication (RF=3). Monitor ISR count. |
| All brokers down | Restart StatefulSet: `kubectl rollout restart statefulset/kafka -n finops-platform` |
| Data corruption | Restore from Kafka MirrorMaker replica or rebuild from PostgreSQL outbox. |
