# Incident Response Runbook

## Severity Levels

| Level | Response Time | Escalation | Example |
|-------|-------------|------------|---------|
| **P1 — Critical** | 15 min | On-call + manager | Data loss, full outage |
| **P2 — High** | 30 min | On-call engineer | Single service down, degraded matching |
| **P3 — Medium** | 4 hours | Next business day | Slow processing, consumer lag |
| **P4 — Low** | Next sprint | Backlog | UI glitch, non-blocking bug |

## Triage Steps

### 1. Identify the Blast Radius
```bash
# Check all pod statuses
kubectl get pods -n finops -o wide

# View recent events
kubectl get events -n finops --sort-by='.lastTimestamp' | tail -20

# Which dependency is down?
curl -s http://api-gateway:8080/api/v1/health
```

### 2. Check Monitoring Stack
- **Grafana**: dashboard *FinOps: Overview*, and from there to the services, traces and logs
- **The alert itself**: [what to do when an alert fires](alerts.md)
- **Temporal Web UI**: `http://temporal-web:8088` → workflow history

### 3. Common Incident Patterns

| Symptom | Root Cause | Fix |
|---------|-----------|-----|
| 502/503 from Gateway | Backend pods not ready | `kubectl rollout restart deployment/reconciliation-worker -n finops` |
| Growing Kafka consumer lag | Worker processing bottleneck | Scale workers: `kubectl scale deployment/reconciliation-worker --replicas=5 -n finops` |
| Temporal workflow stuck | The last error is in its pending activity | Repair the cause; it is repeated for ten minutes and then marked as failed |
| JWT 401 errors | Keycloak cert rotation | Restart gateway to refresh JWKS cache |
| OOMKilled pods | Memory limit too low | Increase limit in K8s manifest, redeploy |

### 4. Post-Incident
1. Create post-mortem within 48 hours
2. Update this runbook with new findings
3. Add Prometheus alert if the failure was undetected
