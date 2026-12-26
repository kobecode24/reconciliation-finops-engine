# The platform

The same files run everything in four "machines" on your own computer and in AWS. Only two folders differ:
[`overlays/local`](overlays/local) and [`overlays/aws`](overlays/aws).

```bash
make cluster
```

You need Docker, [kind](https://kind.sigs.k8s.io/), `kubectl`, `git`, `openssl`, `python3`, 4 processor cores, 16 GB of memory for
Docker alone and 50 GB of disk. The first start takes about half an hour, because it builds the images and downloads the others. It ends when everything is healthy, and prints the addresses
and passwords.

| | |
|---|---|
| Change something | edit it, then `k8s/cluster.sh publish` for settings, or `k8s/cluster.sh release dashboard` for a program |
| Addresses and passwords again | `k8s/cluster.sh passwords` |
| Remove everything | `make cluster-down` |

**The language model** runs next to the cluster, as a container with the name `finops-ollama`, and needs 3 GB more. With too little memory
the whole computer stands still while it loads, and Kubernetes restarts what does not answer. Without the model the system works, and items
that no rule can match simply stay open:

```bash
docker run -d --name finops-ollama --network kind -v ollama:/root/.ollama ollama/ollama
```

```bash
docker exec finops-ollama ollama pull gemma4:e2b-it-qat
```

## What happens at a release

1. `cluster.sh` builds the image, signs its check sum and writes that into the Git server of the cluster.
2. [Argo CD](argocd) sees the merge and applies it. Nobody else changes the cluster, and what somebody changes by hand is put back.
3. [Kyverno](policies) lets only images in that carry our signature.
4. The gateway gets 20%, then 50% of the visitors on the new version. [Argo Rollouts](services/api-gateway.yaml) measures errors and
   response times, and takes a bad version back.
5. When everything else is healthy, the new [worker](services/reconciliation-worker.yaml) runs a check of its own and gets the new work. A step that
   is running ends where it began. A review that waits moves to the new version at its next pause, after a decision or at most 6 hours.

## Who may talk to whom

[`platform/access.py`](platform/access.py) is one table: who calls whom on which port. It writes both the network rules and the rules of the mesh
([`access.yaml`](platform/access.yaml)). Everything that is not in the table is refused, and nothing in our namespace speaks without encryption.
Every call from outside is also checked against [`opa/rights.yaml`](../opa/rights.yaml).

## Prove it

Each task of the plan has a proof that anybody can repeat. It changes the running cluster through pull requests and takes them back.

```bash
k8s/prove.py
```

```bash
chaos/run.py
```

Measured on 25 December 2026 in freshly started clusters, on machines with 4 cores and 16 GB. Nothing was corrected by hand.
Two numbers are the results on two computers:

| | Result |
|---|---|
| Start from nothing | everything healthy after 12 to 18 minutes, nine starts on two computers, with images that were built before |
| `merge` | a merge is live after 26 to 33 seconds, and a change that somebody makes by hand is put back after 6 to 9 |
| `rights` | a right that is taken away in Git is refused after 26 to 72 seconds, no pod restarts. Six ways around the rules do not work |
| `canary` | a version that reaches no other service gets at most 20% of the visitors and is taken back after 45 seconds. 155 of 1,808 calls failed, none after that |
| `images` | a signed image is let in. The same one with a change and without a signature, one from an unknown place and one without a fixed version are refused. The same for the image of a running pod, and for a container that is added for debugging |
| `mesh` | 12 of 12 services refuse a call without encryption |
| `network` | 84 connections tried: 16 are open, 68 are refused, all as in the table |
| `worker` | a new version that cannot continue old runs gets the new work after 139 to 191 seconds. An open review moves over at its next pause, and both runs complete |
| `scale` | 40 files with 800,000 real rows from [bank statements](../samples/README.md) start at the same moment: from 2 to 5 or 6 workers on three machines, 40 of 40 files are imported after 288 and 303 seconds. On one computer that is not faster, because all workers share its four cores: when the files arrived one after another, 3 workers needed 179 seconds, with the upload |
| `restore` | 915,066 of 915,066 transactions and a deleted table are back after 242 seconds |
| `chaos/run.py` | six failures, 6 of 6 passed: 140,000 of 140,000 rows each time, none twice. All files are done after 22 to 94 seconds, and after 123 to 152 when a whole machine is switched off, on two computers |

`make tour` does the same in front of a camera and makes the [film](../tour/finops-tour.mp4).

Failures: [chaos report](../docs/chaos-report.md). Why it is built this way: [decision records](../docs/adr/README.md), 10 to 16.

## In AWS

[`terraform`](../terraform/README.md) creates the network, the cluster, the buckets and the roles. Then Argo CD applies
[`overlays/aws`](overlays/aws) from GitHub. The databases are the same as here, run by operators in three zones.
Fill in [`settings.env`](overlays/aws/settings.env) first; Terraform prints the values. The account number in it is not a secret, but it will be public
in a public repository.

**Not tested:** this has never run in a real account. What is checked is that every file can be built, and Terraform
against a simulated AWS. The signatures of GitHub (`overlays/aws/policies`) need the first real release.

## Limits of the local cluster

- The four machines share one computer. If that one is busy, everything becomes slow together, so the times above are not those of a real cluster.
- The certificate is made by the cluster, so the browser warns once per address.
- [Calico](cluster/calico) enforces the network rules, because the network plugin of kind needs a kernel module that not every system has.
  In AWS its own plugin does it.
- The Git server and the mail server are only for trying it out.
