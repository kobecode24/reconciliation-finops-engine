# Security

**Found a weakness?** Please report it privately under *Security > Report a vulnerability* in this repository, not as an issue. Only the newest version of `main` gets fixes.

What was attacked so far, and the known limits: [security tests](docs/security-tests.md).

**The passwords in this repository are no secret.** Those in `docker-compose.yml`, `.env.example` and `keycloak/` are only for your own machine, and the ports of the
containers are only open there. The [public demo](demo/README.md), the [cluster](k8s/README.md) and [AWS](terraform/README.md) use random ones that are never stored in Git.
