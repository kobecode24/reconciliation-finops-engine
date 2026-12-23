# Chaos report

What happens to files that are being processed when a part of the system disappears? Measured on 2026-12-23 in a local
[kind](https://kind.sigs.k8s.io/) cluster (Kubernetes 1.36, one machine with 4 cores) with `chaos/run.py`: 2 workers, 3 Kafka brokers,
one each of everything else.

Each scenario uploads 6 files with 20,000 rows each, breaks something while all of them are being imported, uploads a 7th file while it is
broken, and then counts in the database.

| What breaks | All files done after | Rows | Doubled | In the audit log | Result |
|---|---|---|---|---|---|
| Both workers are killed | 47 s | 140,000 of 140,000 | 0 | 7 of 7 | passed |
| One of three Kafka brokers is gone and stays away | 9 s, as if nothing had happened | 140,000 of 140,000 | 0 | 7 of 7 | passed |
| The database is killed | 146 s | 140,000 of 140,000 | 0 | 7 of 7 | passed |
| The workers have no network for 40 s | 63 s | 140,000 of 140,000 | 0 | 7 of 7 | passed |
| The file storage is full | - | - | - | - | passed: uploads are refused with 507, nothing half-finished is left, and it goes on when there is space |

The 7th file was accepted in every case, sometimes after a few attempts, as a user would make them. The alerts `ServiceDown` and
`HighErrorRate` fired. The database takes longest because the worker waits 60 seconds for an answer before it gives a connection up.

## What it found

The first runs did not pass. The unit and integration tests were green all the time; these only showed in a real cluster:

| Found | Consequence | Fix |
|---|---|---|
| A database that vanishes does not close its connections. The import waited for an answer that never came, and its heartbeat went on | One of 7 files hung for up to an hour | Time limit for answers of the database, now also a test (`OutageIntegrationTest`) |
| The other way round, the database kept the locks of a client that had vanished | The next attempt waited for them | Time limit for idle transactions |
| Topics had one copy, although there are three brokers | A third of the events waited until the broker was back | The cluster decides how many copies there are |
| Java was allowed 75% of the memory for its heap, and needs about 300 MB on top | Kubernetes killed workers under load | 60% |
| Kubernetes sets `REDIS_PORT` to `tcp://...`, because there is a service named `redis` | The gateway did not start | Switched off |
| With the profile `prod` the audit service did not create its tables | No audit log in production | It does, and its test runs with this profile |
| The gateway looked for the keys of Keycloak at `localhost` | Every request failed | Same setting as in the other services |
| The address for traces was used twice, `/v1/traces/v1/traces` | No traces | Only the address of the server is set |
| OpenCost was not allowed to read one kind of object | No cost data | Permission added |

## Limits

- `kubectl` and the firewall of the node instead of Chaos Mesh, as the plan said. It needs no privileged pods, and unlike Chaos Mesh the script counts
  afterwards.
- Everything is on one node. The loss of a machine is not tested.
- The database is one instance with a volume. A failover to a replica (Multi-AZ in AWS) should look the same to the services, but is not tested.

## Repeat it

You need Docker, [kind](https://kind.sigs.k8s.io/), `kubectl` and about 10 GB of free memory.

```bash
make cluster
```

```bash
chaos/run.py
```

```bash
make cluster-down
```

Scenarios can be chosen: `chaos/run.py worker kafka`. Grafana is at <http://localhost:13000> (`admin` / `admin`).
