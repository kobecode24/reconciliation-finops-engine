# Demo

The whole system with two months of sample data, on a laptop or as a public demo on a small server.

## On a laptop

You need Docker with Compose 2.24.4 or newer, `make`, 5 GB of memory for Docker and about 12 GB of disk.

```bash
make demo
```

This builds the images, starts everything and loads the data. At the end it prints the address,
<http://localhost:8090>, and the users. The password is the user name plus `123`.

| Look at | Sign in as |
|---|---|
| **Reconciliations**, the older one: finished and signed off, with a payment of 6,700.00 for three invoices | `auditor` |
| **Review**: suggestions that wait for a second person, with the reason of the AI | `checker` |
| **Open items**: a customer who paid too little, with a due date and comments | `maker` |
| **Audit log**: every step above, and **Check integrity** | `auditor` |
| an organization that sees nothing of all this | `globex-maker` |

`make demo` a second time starts it again and keeps what you did. `make demo-down` removes everything but the images.
Another port: `DEMO_PORT=9000 make demo`.

**The AI answers are recorded.** The real model needs 4.3 GB of disk and 6 GB of memory. Instead, a small server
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

Update to a new version: `git pull && demo/demo.sh server`. Remove it: `demo/demo.sh server-down`.

## Record the answers again

After a change of `load.py`, of the instructions in `match-assistant.txt` or of the model, on your own machine:

```bash
demo/demo.sh record
```

It starts the demo with the real model, asks everything once and writes `answers/answers.json`. The answers are not edited: if the
model is wrong, the demo shows it.
