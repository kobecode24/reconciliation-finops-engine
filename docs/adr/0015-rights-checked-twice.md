# 15. Rights are checked twice

**Status:** Accepted 2026-12-24

## Context

Who may do what was only written in the code of the services. Taking a right away from a role needed a release, and a service that forgot its check was open.

## Decision

Each call to `/api` is checked in two places:

1. **At the entry**, before it reaches a service. The public gateway asks Open Policy Agent, which reads one list: `opa/rights.yaml`. What is not on the list is refused.
2. **In the services**, as before, and there also what a list of paths cannot know: that nobody approves their own upload, and which rows belong to the organization.

Both check the signature of the token themselves.

## Consequences

- A right can be taken away without a release and without a restart. Measured: it counted 26 seconds after the merge, in an earlier run 81.
- Attempts to get around the check with odd spellings of a path did not work. A double slash did at first; `k8s/prove.py rights` now tries six of them.
- All rights of the API are on one page that an auditor can read. `opa/authz_test.rego` tests them.
- A forgotten check in a service is covered by the entry, and a call that gets around the entry by the services.
- The entry can only take away. To give a role something new, the service has to allow it too, and that is a release.
- Every call waits for one more answer, and without Open Policy Agent nobody gets in. So two copies of it run. If none answers, people get a 503 "try again". The default of Istio
  is a 403, which would tell them that they have no right.
- The connection for live messages (`/ws`) is not on the list. Only the services check it.

## What speaks against it

The same rights are written down twice, in two languages. If they differ, a user gets a 403 that is hard to explain, or one of the two layers is weaker than everybody believes, and nothing
compares them automatically. They were compared once, on 2026-12-24, by reading: 47 addresses with 7 kinds of callers. The only difference was the description of the API for
test data, which the service shows to everybody who is signed in and the entry only to makers, analysts and admins. For a system with few roles that rarely change, the check in the services alone would do.

## What would change our mind

If the two lists drift apart in practice. Then the services keep only what they alone can know, or a test is generated from `rights.yaml` that tries every line against them.

Sources: [OWASP: microservices security](https://cheatsheetseries.owasp.org/cheatsheets/Microservices_Security_Cheat_Sheet.html),
[Open Policy Agent with Envoy](https://github.com/open-policy-agent/opa-envoy-plugin),
[Kubernetes: how a changed ConfigMap reaches a pod](https://kubernetes.io/docs/concepts/configuration/configmap/)
