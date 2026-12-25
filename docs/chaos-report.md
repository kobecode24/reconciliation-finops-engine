# Chaos report

What happens to files that are being processed when a part of the system disappears? Measured on 2026-12-25 with `chaos/run.py` in the local cluster of
[`make cluster`](../k8s/README.md): Kubernetes 1.37 with four "machines", three copies of the database, three Kafka brokers and two or more of each service except the notifications. All of it runs on
one computer with 4 cores and 16 GB, together with the mesh, Argo CD and the monitoring.

Each scenario uploads 6 files with 20,000 rows each, breaks something while they are being imported, uploads a 7th file while it is
broken, and then counts in the database. Before the next scenario it waits until everything has healed.

**The rows are real**: 140,000 rows from bank statements of political parties in Brazil, as the banks sent them to the electoral court ([source and licence](../samples/README.md#the-source),
level 1, bank side only). They are imported and not matched. Every row has the number that it had in the download, so a doubled one cannot hide behind another that looks the same, and
the sum has to be right: -183,581,596.21 reais.

| What breaks | All files done after | Everything healed | Rows | Doubled | Sum | In the audit log |
|---|---|---|---|---|---|---|
| All workers are killed | 87 s | 8 s later | 140,000 of 140,000 | 0 | to the cent | 7 of 7 |
| One of three Kafka brokers is killed | 33 s | 7 s later | 140,000 of 140,000 | 0 | to the cent | 7 of 7 |
| The main copy of the database is killed | 58 s | 46 s later | 140,000 of 140,000 | 0 | to the cent | 7 of 7 |
| **A whole machine is switched off**, the one with the main database and 31 other pods, and stays off until all files are done | 146 s | 10 s later | 140,000 of 140,000 | 0 | to the cent | 7 of 7 |
| The workers have no network for 40 s | 66 s | 23 s later | 140,000 of 140,000 | 0 | to the cent | 7 of 7 |
| The file storage is full | - | 10 s later | - | - | - | - |

All six passed. When the storage is full, uploads are refused, nothing half-finished is left, and it goes on when there is space. No event was left over in any case.
Another copy of the database takes over about 25 seconds after the main one is killed, 17 of them are the time after which it may be sure that the old one has stopped.

**The same day, some hours before**, with real payments of a city: 62, 22, 72, 133 and 84 s, also nothing lost or doubled. But after the main copy of the database was killed, another copy did
not come back by itself. It had to be built again by hand, in 36 seconds ([runbook](runbooks/alerts.md#databasecopymissing)). This time that did not happen.

Measured before with generated rows, on two computers: 58 and 70 s for the workers, 35 s for Kafka, 45 and 94 s for the database, 61 s for the network, and 123, 140 and 152 s for a whole
machine. The longest interruption for a visitor was 76 seconds then. Also there nothing was lost or doubled. In the recording for the film, with real rows, it was 131 s, and 97 s for a visitor.

Before all the mistakes below were fixed, the loss of a machine took 201 seconds, and in the worst run 517. Nothing was lost then either.

## What people notice

When a machine is switched off, calls that were on their way to it get no answer. In the first 45 seconds after that:

| | Calls that worked | Refused with 403 |
|---|---|---|
| Before | 37 of about 100 | 60 |
| Now | 366 of 380 | 0 |

The 403 was the worse part: it tells people that they have no right, although only a part of the system was away. Now they get a 503 and can try again. The entry also stops asking a copy
that does not answer after two attempts, instead of waiting until Kubernetes notices the dead machine.

## What it found

The unit and integration tests were green all the time. These only showed in a real cluster.

**Second round, with operators, three copies and a mesh:**

| Found | Consequence | Fix |
|---|---|---|
| The notification service started before Kafka. Its topic was never created, and nobody said so. The outbox sends in batches, and one missing topic stopped the whole batch | No event of any service went out, and new runs did not start | A service does not start without its topics. A topic that does not work holds back only its own events (`outboxOnlyHoldsBackTheBrokenTopic`). The runs that hung then finished by themselves |
| Three copies of the database, but the operator that chooses the next main copy ran only once, on the machine that died. Kubernetes moves a pod only after 5 minutes | Nobody took over for 7 minutes | Two copies of the operator, its backup plugin and other parts that everything needs. The remaining operators move after 30 s. Now it takes 75 to 95 s |
| Every worker kept 25 database connections, also when idle. With 8 workers and the rest it was 233, at about 5 MB each | Kubernetes killed the main database for its memory, and then the next copy too | At most 8 for each instance, 2 when idle |
| While the database was away, consumers gave up after 5 attempts and put good messages aside | Nothing was lost, but somebody would have had to send them again | They wait as long as the database, Redis or Temporal is away. Only messages that fail for their own reason are put aside |
| The login service ran once, in a StatefulSet. Kubernetes never moves such a pod away from a dead machine by itself | Nobody could sign in until the machine was back | Two copies on two machines |
| When the check of the rights did not answer, the entry said 403. When the keys of the login service could not be fetched, it said "please sign in" | People were told something wrong, see above | 503 in both cases |
| A Temporal that starts looks for the others in the database, once, and [only counts signs of life of the last 20 seconds](https://github.com/temporalio/temporal/blob/v1.33.0/common/membership/ringpop/monitor.go). The database had just moved, so the sign of the living one was older, and the new one formed a group of its own | Both took the same 512 parts of the work from each other, 100 to 200 every minute, for ever. Work was handed out minutes late. This was the main reason for slow work after a failure | A new one waits until it can see every living one (`k8s/platform/wait-for-others.sh`), but not longer than 20 minutes: Linux gives up a connection to a dead machine [after about 15](https://docs.kernel.org/networking/ip-sysctl.html). After the next failure they had 261 and 251, together 512 |
| The first version of that fix had a mistake itself. It asked who else is there, and only then whether the name service answers. The name service came back exactly between the two questions, so "no answer" looked like "nobody" | Temporal was split again | First the name service, then the question, and the good answer three times in a row. In the next run a new Temporal waited 9 seconds, saw the other one, and they had 245 and 267 of the 512 parts. The case that the name service does not answer at all is only simulated. `chaos/run.py` now only passes if everything has healed afterwards, and it counts the parts that each Temporal holds. A fix needs the same proof as the mistake |
| Both copies of the name service of Kubernetes ran on the machine that was switched off, because both start on the machine that is ready first. Kubernetes replaces them only after 5 minutes | For 5 min 48 s no program found another one, and this failure took 517 s | They run on different machines and leave a dead one after 30 seconds. In the next run the machine took 140 s |
| Temporal's older database driver can [wait for ever](https://github.com/temporalio/temporal/issues/12246) for a database on a dead machine | Temporal hangs | The newer driver, `postgres12_pgx` |
| The file storage repairs a file with a missing copy only when somebody reads it | Hours after a failure, 25 of 320 files were still on 2 of 3 machines only. The next failure could have made them unreadable | A job looks at all files every 10 minutes, which takes 6 seconds for 321 files |
| The API server of Kubernetes had a memory limit close to what it needs. It collected garbage without a break | It used 2.3 of 4 processor cores with the cluster at rest, and everything was slow after a failure | 2,400 MB instead of 1,400. Measured for 20 seconds at rest: 1 garbage collection instead of 33, and 0.2 cores |
| The first start from nothing never finished: the release of the gateway waited for its public route, and the route waited for the gateway. Neither Kubernetes nor Argo CD notices such a circle | A cluster that was already running showed nothing of it. A clean start did | The order of the start is different, and a start from nothing is part of the check |
| A reconciliation of 915,000 real payments is stored in one transaction, and the database wrote 7.5 GB of log in 7 minutes. The archive took one file after the other and could not keep up | 474 files waited until the disk was full, and the main database stopped | The log is compressed, four files go into the archive at a time, and an alert watches it (`DatabaseLogPilesUp`). The same reconciliation again: at most 8 files waited, at most 785 MB of log, none failed. The archive takes 14 to 20 MB per second. A burst of 29 let 125 files wait, and they were gone after 90 s. With eight files at a time the archiver was killed for its memory, so four is the measured choice |
| Argo CD deleted the old copy of the settings as soon as they changed. An old version of the worker that waited for a review still refers to it, and could not start again when its pod was replaced | The review hung for ever, while Argo CD said "Synced" and "Healthy" | Old copies stay. In the test the old pods were ready after 28 s, and the review was completed 8 s later |
| The connection to the file storage broke in the middle of a CSV with 492,000 rows, and the reader called that "Line 478404: Not valid CSV". Only on machines with one processor: with more, the library reads in a thread of its own and reports it differently. camt.053 and Excel had the same mistake | A good file was refused for ever instead of being read again | The import remembers that the connection broke, and tries again (`StatementImportServiceTest`) |
| Temporal answers only one waiting question about a release at a time. The scaling and the controller of the workers both ask there | On a full cluster an old version of the worker stayed | 20 questions at a time |
| Argo CD showed "Healthy" although no worker and no login existed, because it does not know these kinds of objects | A broken release would have looked fine | Health checks for them |
| Found with real payments: the main copy of the database was killed, and the third copy had read the end of its log from the archive before it heard of the new main copy. It was ahead of the new one and could never follow it again ([known upstream](https://github.com/cloudnative-pg/cloudnative-pg/issues/11715)) | No row was lost or doubled, but there were only two copies of three, and nobody was told | Still needs a person: the operator locks such a copy on purpose. New are an alert (`DatabaseCopyMissing`), a [runbook](runbooks/alerts.md#databasecopymissing) and a line in the result of `chaos/run.py`. Built again, the copy was back after 36 seconds |

**First round, on 2026-12-23, with one copy of the database:**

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
- The four machines share one computer. If it is busy, everything becomes slow together, so the times are not those of a real cluster. The loss of a whole
  data center in AWS should look like the loss of a machine here, but is not tested.
- **One failure at a time.** The file storage of the local cluster keeps each file on 6 disks in 3 machines, and any 3 of them are enough to read it, so it survives one machine. When a second one was
  switched off a minute after the first came back, before the disks were repaired, files could not be read until it was back. Nothing was lost and all 7 files were imported by themselves,
  but it took about 15 minutes. Now the copies are repaired after at most about 10 minutes, and only then the next machine may fail. In AWS the files are in S3.
- If the machine that fails also held one of the two public entries, some connections hang for about 40 seconds, until Kubernetes notices that it is gone.
- 16 GB are tight for the cluster with the language model. With too little memory the computer stands still for half a minute while the model loads, and Kubernetes restarts what does not answer, the database too.
- The times are single measurements, not averages. Only the loss of a machine was measured three times.

## Repeat it

What you need for it is in [k8s](../k8s/README.md).

```bash
make cluster
```

```bash
chaos/run.py
```

```bash
make cluster-down
```

Scenarios can be chosen: `chaos/run.py worker machine`. To watch, open Grafana at <https://grafana.finops.localhost:8443>. `k8s/cluster.sh passwords` shows the password.
