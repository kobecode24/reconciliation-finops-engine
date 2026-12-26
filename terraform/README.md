# AWS with Terraform

**State: tested, never applied to a real account.** There is no AWS account for this project yet. Everything up to
`apply` is done and checked; the [guide](#apply-look-at-it-destroy-it) below takes one sitting.

## What it creates

| File | What |
|---|---|
| `network.tf` | Network in three zones. Machines are private, only load balancers are public |
| `cluster.tf` | EKS 1.37, one group of machines per zone, encrypted disks |
| `storage.tf` | Buckets for files, audit archive (locked for 7 years) and database backups, one encryption key |
| `secrets.tf` | Generated passwords in Secrets Manager. They are never in the state or in a plan |
| `access.tf` | One role per service account through EKS Pod Identity, no stored keys |
| `bootstrap/` | Applied once before the rest: bucket for the state, login for GitHub Actions |

PostgreSQL, Kafka, Keycloak, Temporal and Redis run in the cluster, with the same manifests as on your machine.
Argo CD installs them, together with the AWS Load Balancer Controller, External Secrets and a storage class.
Terraform stops where the cluster begins, so a plan never needs a running cluster.

`environments/demo.tfvars` is for one afternoon and can be destroyed with everything in it.
`environments/production.tfvars` cannot: cluster and buckets are protected, and **nobody can delete the audit archive
before its 7 years are over**, not even AWS. The only way out is to close the account.

Uploaded files are never deleted unless `files_retention_days` is set. After 30 and 90 days they move to
cheaper classes that can still be read at once.

## Cost

List prices of us-east-1 from the [public price list](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/index.json),
read on 2026-12-24, in USD without tax and without free allowances.

| | Demonstration, per hour | Production, per month (730 h) |
|---|---|---|
| EKS | 0.10 | 73 |
| Machines | 0.26 (3 × m6a.large) | 378 (3 × m6a.xlarge) |
| NAT gateways with address | 0.05 (1) | 110 (3) |
| Load balancer with 3 addresses | 0.04 | 32 |
| Disks | 0.03 (315 GB) | 37 (465 GB) |
| Keys, secrets | 0.004 | 3 |
| Files, traffic, logs | | 19 (100 GB files, 100 GB through NAT, 200 GB between zones, 20 GB logs) |
| **Sum** | **0.49** | **about 650** |

Three hours cost **about 2 USD**: 1.47 for the time and 0.68 for some 15 GB of images through the NAT gateway. The
amounts of data are assumptions, everything else follows from the configuration. The disks are those of the machines, 50 GB
for each copy of PostgreSQL and 5 GB for each broker of Kafka. Spot machines cost about 0.15 less
per hour, which is not worth a machine that disappears during the demonstration.

After about 14 months AWS stops standard support of a Kubernetes version and charges 0.50 more per hour. The cluster is set
to be updated instead (1.37: 2027-12-01).

## Tests

Run on 2026-12-24 with Terraform 1.17.3 and AWS provider 6.75.0:

| Test | Result |
|---|---|
| `terraform fmt`, `terraform validate` | clean, both folders |
| `terraform test`, without an account | 7 of 7 for each of the two environments, 4 of 4 for `bootstrap/` |
| `tflint` 0.66 with all Terraform rules and the AWS rules | nothing found |
| `trivy config` 0.77, high and critical | nothing, with two exceptions that are explained in the code |
| Bootstrap on a [fake AWS](tests/fake-aws/run.sh) (moto 5.2.7) | 14 resources, second plan empty, destroyed |
| `demo` on the fake | 134 resources, second plan empty, destroyed together with a file in the locked archive, nothing left |
| `production` on the fake | 147 resources, second plan empty |

The tests check: three zones, nothing public, no API that is open to everyone, encryption, 7 years of retention, which
service account gets which rights, and that only this repository and its environment `aws` can log in. On the fake also:
machines keep their role from the pods, no password is in the state, and buckets refuse unencrypted connections.

```bash
terraform init -backend=false
terraform test -var-file=environments/demo.tfvars          # and production.tfvars
(cd bootstrap && terraform init && terraform test)
tflint --init && tflint --recursive --config=$PWD/.tflint.hcl
TRIVY_MISCONFIG_SCANNERS=terraform trivy config --severity HIGH,CRITICAL \
  --tf-vars environments/production.tfvars --ignorefile .trivyignore .
tests/fake-aws/run.sh                                      # needs moto, see the file
```

**What the fake does not prove.** It stores what it is sent and does not check rights, quotas, or whether machine
types and versions exist. No machine starts, no pod runs, and no role is ever really used. Its answers for
add-ons, access entries and Pod Identity are written by us. So these stay open until the first real apply: that the
rights of each role are enough, that GitHub can log in, that machines join the cluster, and the real cost.

## Apply, look at it, destroy it

Plan three hours. You need an AWS account with a payment method, [Terraform](https://developer.hashicorp.com/terraform/install)
1.17, the [AWS CLI](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html) 2, `kubectl` and `jq`.
All commands start in `terraform/`.

**1. Log in and check the account.** Use an administrator from IAM Identity Center, not the root user.

```bash
aws login          # needs version 2.32 or newer; or: aws configure sso
aws sts get-caller-identity
aws service-quotas get-service-quota --service-code ec2 --quota-code L-1216C47A --region us-east-1 --query Quota.Value
```

The last number must be 6 or more (processors). New accounts often have less; ask for more in the console under
*Service Quotas* and wait for the answer before you go on. Then set an alarm in case something is forgotten:
*Billing > Budgets > Create budget > Monthly cost budget*, 10 USD, with your e-mail address.

**2. Bootstrap.**

```bash
cd bootstrap
terraform init
terraform apply -var disposable=true
terraform output -raw backend > ../backend.hcl
cd ..
```

**3. Your own values** go into `local.auto.tfvars`, which git ignores. The administrator is the role behind your login, not
the session: for Identity Center take the ARN from `aws iam list-roles --query "Roles[?contains(RoleName, 'AWSReservedSSO')].Arn"`.

```hcl
api_allowed_cidrs  = ["203.0.113.7/32"]                       # curl https://checkip.amazonaws.com
cluster_admin_arns = ["arn:aws:iam::111122223333:role/..."]
dashboard_origins  = ["https://finops.your-domain.com"]
```

For real mails and alerts in Slack add `external_logins = { mail_username = "...", mail_password = "...", slack_url = "..." }`.
After a later change also count up `external_logins_version`. The workflow on GitHub does not know these logins and would
reset them, so with them always apply from your own machine.

**4. Plan and apply** (about 20 minutes).

```bash
terraform init -backend-config=backend.hcl -backend-config="key=demo.tfstate"
terraform plan -var-file=environments/demo.tfvars -out=demo.tfplan
terraform show -no-color demo.tfplan > plan.txt                # keep this, it is a result of roadmap 6.12
terraform apply demo.tfplan
$(terraform output -raw kubeconfig_command)
kubectl get nodes -L topology.kubernetes.io/zone               # three, each in another zone
```

`plan.txt` contains your account number. Replace it before you publish the file.

**5. Install the system** with Argo CD. It reads everything from git, also the names that Terraform has just created.
Write them into a file, look at it, commit it and push it to `main`. `DOMAIN` is the part after `https://` in
`dashboard_origins`.

```bash
terraform output -json | jq -r --arg domain finops.your-domain.com --arg repository https://github.com/OWNER/REPOSITORY.git '
  "DOMAIN=\($domain)",
  "REPOSITORY=\($repository)",
  "AWS_REGION=\(.region.value)",
  "CLUSTER_NAME=\(.cluster_name.value)",
  "VPC_ID=\(.vpc_id.value)",
  "FILES_BUCKET=\(.files_bucket.value)",
  "ARCHIVE_BUCKET=\(.archive_bucket.value)",
  "ARCHIVE_LOCK_MODE=\(.archive_lock_mode.value)",
  "BACKUPS_BUCKET=\(.backups_bucket.value)",
  "APP_SECRET=\(.app_secret_name.value)",
  "EXTERNAL_SECRET=\(.external_secret_name.value)"' > ../k8s/overlays/aws/settings.env
```

The names of the buckets contain your account number. That is no password, but it stays in the history of git, also when
the repository becomes public later.

Then the images. Every merge into `main` lets CI build, check and publish them. When it is done, write their check sums
into the overlay and push that to `main` as well. The cluster only starts images with a check sum that CI has vouched for.

```bash
commit=$(git rev-parse origin/main)
for service in api-gateway reconciliation-worker audit-service notification-service dashboard; do
  image=ghcr.io/kobecode24/reconciliation-finops-engine/$service
  digest=$(docker buildx imagetools inspect "$image:$commit" --format '{{.Manifest.Digest}}')
  IMAGE=$image DIGEST=$digest perl -pi -e 's/newName: \Q$ENV{IMAGE}\E, .*? \}/newName: $ENV{IMAGE}, digest: "$ENV{DIGEST}" }/' ../k8s/overlays/aws/finops/kustomization.yaml
done
git diff ../k8s/overlays/aws/finops/kustomization.yaml         # five check sums
```

**This needs a public repository.** The cluster has no login for private images, and GitHub signs those of a private repository only in the
Enterprise plan. A new image is private also in a public repository: make each one public once, under *Packages > Package settings*.

While the repository is private, Argo CD needs a token that may only read: *GitHub > Settings > Developer settings >
Fine-grained tokens*, only this repository, *Contents: Read-only*, valid for one day. `read` keeps it out of the history of your
terminal.

```bash
kubectl apply --server-side -k ../k8s/argocd

read -rs token
printf %s "$token" | kubectl create secret generic repository -n argocd --from-literal=type=git \
  --from-literal=url=https://github.com/OWNER/REPOSITORY.git --from-literal=username=git --from-file=password=/dev/stdin
kubectl label secret repository -n argocd argocd.argoproj.io/secret-type=repository

kubectl apply -f ../k8s/overlays/aws/apps.yaml
kubectl get applications -n argocd -w                          # until all are Healthy, then Ctrl+C
kubectl get gateway -n gateway public -o jsonpath='{.status.addresses[0].value}'
```

The last line is the address of the load balancer. Create a CNAME record to it at your DNS provider for `DOMAIN`, one address serves everything.
Delete it after the demonstration.

**6. Screenshots.**

- Terminal: `terraform apply` with "Apply complete", and `kubectl get nodes -L topology.kubernetes.io/zone`
- Terminal: `kubectl get pods -A`
- AWS console: *EKS > finops-demo > Compute*, and *Access* with the Pod Identity associations
- AWS console: *S3 > finops-demo-archive-... > Properties*, the section *Object Lock*
- Argo CD with all applications green, and the dashboard with a finished reconciliation
- Two days later, because AWS counts with delay: *Billing > Cost Explorer*, grouped by service, for the real cost

**7. Destroy.** First what the cluster made by itself: a load balancer that is still there blocks the network from
being deleted. Argo CD must stop before, otherwise it brings everything back.

```bash
kubectl -n argocd scale statefulset/argocd-application-controller deployment/argocd-applicationset-controller --replicas=0
kubectl delete gateways.gateway.networking.k8s.io --all -A --timeout=5m
kubectl get services -A -o json | jq -r '.items[] | select(.spec.type=="LoadBalancer") | "\(.metadata.namespace) \(.metadata.name)"' |
  while read -r namespace name; do kubectl -n "$namespace" delete service "$name" --timeout=5m; done
aws elbv2 describe-load-balancers --region us-east-1 --query 'LoadBalancers[].LoadBalancerName'   # must be []

terraform destroy -var-file=environments/demo.tfvars
```

Disks of the databases outlive the cluster. This lists and deletes the ones that a cluster made and nothing uses.
**Leave it out if other clusters run in this account.**

```bash
for disk in $(aws ec2 describe-volumes --region us-east-1 --output text --query 'Volumes[].VolumeId' \
    --filters Name=status,Values=available Name=tag:ebs.csi.aws.com/cluster,Values=true); do
  aws ec2 delete-volume --region us-east-1 --volume-id "$disk"
done
```

Then the bootstrap, last, because the state of everything else lies there:

```bash
(cd bootstrap && terraform destroy -var disposable=true)
```

**8. Check that nothing is left that costs money.** It must end with "Nothing is left." Look again the next day, and in
*Cost Explorer* after two days.

```bash
./leftovers.sh us-east-1
```

The encryption keys wait 7 days for their deletion, which is free.

## Apply from GitHub Actions

`.github/workflows/terraform.yml` tests every change. With an account it also makes a plan for each pull request, and
applies or destroys by hand after an approval. Argo CD reads from git, so GitHub needs no access to the cluster.

1. Set the variables of the repository from `terraform -chdir=bootstrap output github_variables`, and also
   `TF_DASHBOARD_ORIGINS` and `TF_CLUSTER_ADMIN_ARNS`, both as lists: `["https://..."]`.
2. Set the secret `TF_API_ALLOWED_CIDRS`: `["203.0.113.7/32"]`, or `[]` for no access from outside.
3. Create the environment `aws` with yourself as *required reviewer* and only the branch `main`.

**GitHub offers required reviewers for private repositories only in the Enterprise plan.** While this repository is
private, an apply would run without an approval, so leave `TF_PLAN_ROLE` empty and use the guide above.

The plan role can read settings, but no files, secrets or logs. The apply role can create roles only for this project and
only within a limit, so that it cannot make itself an administrator. Neither works from another repository.
