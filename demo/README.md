# Demo

The whole system with real payments of three accounts, on a laptop or as a public demo on a small server.

## On a laptop

You need Docker with Compose 2.24.4 or newer, `make`, 5 GB of memory for Docker and about 12 GB of disk.

```bash
make demo
```

This builds the images, starts everything and loads the data. At the end it prints the address,
<http://localhost:8090>, and the users. The password is the user name plus `123`.

| Look at | Sign in as |
|---|---|
| **Reconciliations**, "Party account A", July: finished and signed off. One payment of 6,312.88 settles three entries in the books. Below it the **Timeline** | `auditor` |
| **Review**: six suggestions of the AI for "Party account B". One of them connects 142.44 with 140.19, and that is wrong. Would you have seen it? | `checker` |
| **Open items**: what is only on one side, with a reason, a due date and comments | `maker` |
| **Audit log**: every step above, and **Check integrity** | `auditor` |
| **System**: what happens in the background. For all organizations together only the operator sees it. There is no Prometheus here, and the page says so | `maker`, `operator` |
| an organization that sees nothing of all this | `globex-maker` |

**The payments are real**, on both sides: what the bank reported, and what the owner of the account declared ([six months of 2025](../samples/real-pairs/README.md)). The accounts belong to political
parties in Brazil and are only called A to E. The two people decide with something that the system does not know, the registration number of each company, so their decisions are right.
Source: Tribunal Superior Eleitoral (TSE), Creative Commons Attribution, changed: only payments between organizations.

`make demo` a second time starts it again and keeps what you did. `make demo-down` removes everything but the images.
Another port: `DEMO_PORT=9000 make demo`.

The sample data also fits any other installation with the users of the project, for example the cluster:
`demo/load.py --url https://finops.localhost:8443 --login https://login.finops.localhost:8443/realms/finops --insecure`.

**The AI answers are recorded.** The real model needs 4.3 GB of disk and another 6 GB of memory, together 10 GB for Docker. Instead, a small server
(`answers/server.py`) gives the answers that the real model gave to the same questions. The dashboard and the audit
log mark them with "(recorded)". Questions that were not recorded, for example about your own files, get "no match", so
those items stay open. To ask the real model:

```bash
make demo-down
make demo AI=real
```

## On a server

You need a server with 8 GB of memory, 40 GB of disk and Docker, and a domain whose A record points to it. Open the ports 80 and 443 and
nothing else but SSH. Do not add an AAAA record: Docker would hide the address of visitors with IPv6, and all of them would share one
limit.

```bash
git clone https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine.git
cd Distributed-FinOps-Reconciliation-Engine
demo/demo.sh server demo.example.com
```

[Caddy](https://caddyserver.com/docs/automatic-https) gets the certificate by itself. Visitors sign in as `guest` / `guest`. All other
passwords are random and only in `demo/.env` on the server, among them those of `maker`, `checker` and `admin`.

To try it on your own machine, use a name like `demo.localhost`. Caddy then signs the certificate itself, and the browser warns.

| Protection | How |
|---|---|
| The guest changes nothing | role `finops-auditor`, checked by the services |
| Nobody changes the guest | no password change, no second factor, account page and administration of Keycloak not reachable |
| Nobody locks the guest out | no lock after wrong passwords; the other passwords are 128 bits or more |
| One visitor cannot take it all | 20 requests per second and 50 connections per address, files up to 5 MB, a memory limit for every container |
| Addresses of visitors stay private | they are not passed on, so they do not appear in the audit log that every guest can read |

Prove it, also after every change:

```bash
demo/check_guest.py https://demo.example.com
```

**Every night at 03:00 UTC** the container `reset` deletes the databases, the files, the workflows, the messages and the users, and loads
the sample data again. Only the certificates stay. Visitors see a note while it runs. Another time: `RESET_AT` in `demo/.env`,
then `demo/demo.sh server`. Right now: `demo/demo.sh reset`. What it did: `docker logs finops-demo-reset-1`.

If the server was switched off during a reset, the container starts it again.

Update to a new version: `git pull && demo/demo.sh server`. Remove it: `demo/demo.sh server-down`.

### Which server

The containers of the demo use 3.0 GB of memory (measured on 25 December 2026, x86). Building the images needs more for a while, so 8 GB
is comfortable. ARM servers were not tested.

Prices found on 25 December 2026, without VAT. Most come from price trackers, which disagree now and then, so look at the page of
the provider before you order:

| Server with 8 GB | Per month |
|---|---|
| Contabo | about 4.40 to 6.00 EUR, the low price only with a long contract |
| OVHcloud VPS | about 7 to 8.50 EUR |
| Hetzner CX33 | 8.49 to 8.99 EUR, often sold out (4.99 before April, prices rose twice in 2026) |
| Hetzner CAX21 (ARM) | 10.49 EUR |
| netcup | about 12 to 16 EUR |
| Oracle Always Free (ARM) | 0 EUR for 2 CPUs and 12 GB. It was 4 CPUs and 24 GB until June 2026 |

Oracle's offer is large enough, but it is the weakest choice for a demo that is always online: Oracle may take back
machines that are idle for seven days, free machines are often sold out, and the limit was halved without an announcement.
A small paid server without a long contract is the better choice.

Sources: [Oracle, Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm),
[the change in June](https://terminalbytes.com/oracle-cloud-free-tier-changes-2026/),
[Hetzner, announcement](https://www.hetzner.com/pressroom/standardization-and-price-adjustment-of-our-server-products/),
[Hetzner prices](https://cloudtally.eu/hetzner-cloud-prices), [comparison of 8 GB servers](https://vpsscouter.com/cheapest-vps/8gb-ram),
[another one](https://stackrates.ai/vps/8gb-ram/).

### Not tested yet

Written on 24 December 2026. Remove a line when somebody has done it.

- `make demo` on a normal machine from an empty Docker. The images were built from the same Dockerfiles, but one by one and not
  by `docker compose build`.
- The public demo with a real domain and a certificate of Let's Encrypt. It ran as `demo.localhost`.

## Record the answers again

After a change of `load.py`, of the instructions in `reconciliation-worker/src/main/resources/prompts` or of the model, on your own machine:

```bash
demo/demo.sh record
```

It starts the demo with the real model, asks everything once and writes `answers/answers.json`. The answers are not edited: if the
model is wrong, the demo shows it.
