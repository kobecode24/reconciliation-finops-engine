# Security

**Found a vulnerability?** Please [report it privately](https://github.com/kobecode24/reconciliation-finops-engine/security/advisories/new) and not as an issue, so that it
can be fixed before its disclosure. Helpful are the steps to repeat it, and what somebody could do with it. Only the newest version of `main` gets fixes.

What was attacked so far, and the known limits: [security tests](docs/security-tests.md).

**The passwords in this repository are no secret.** Those in `docker-compose.yml`, `.env.example` and `keycloak/` are only for your own machine, and the ports of the
containers are only open there. The [public demo](demo/README.md), the [cluster](k8s/README.md) and [AWS](terraform/README.md) use random ones that are never stored in Git.
