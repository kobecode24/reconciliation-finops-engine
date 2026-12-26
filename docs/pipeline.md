# The pipeline

What is checked before a change gets in, how the images are protected on their way, and which settings on GitHub belong to it.

## Before a commit

| Command | What it does |
|---|---|
| `make check` | Everything that needs no running system, in about a minute. `scripts/check.sh shell python` runs only some of it |
| `make test` | All tests of Java, the dashboard and Python |
| `make hooks` | From then on Git refuses a commit with a password in it |

The pipeline calls the same scripts. The programs that check are containers in fixed versions ([tools/compose.yml](../tools/compose.yml)): they can read the
repository but not change it, and most of them have no network.

## On every pull request

| Job | What it finds |
|---|---|
| Test (4 services) | Broken behaviour, less than 80% covered lines, typical mistakes and weak spots in the code (SpotBugs with FindSecBugs), contracts between the services that changed |
| Quality of the matching tests | Whether a test fails when the matching is changed on purpose, in 542 places |
| Test dashboard | Types, rules, tests, coverage, and packages without the signature of the npm registry |
| Test data-synthesis-service | Strict types (mypy), tests, and packages whose check sum is another one |
| Check files | See the next table |
| Browser tests and security scan | The whole system as a user sees it, and attacks with OWASP ZAP ([what was attacked](security-tests.md)) |
| Images | Known weak spots in all six images, with the exact versions that are delivered |
| CI passed | Only green if all of them are. This is the one check that protects `main` |

| Check | With |
|---|---|
| `links` `versions` `generated` | Own scripts: broken links in the documents, one program in two versions, files that a script should have written again |
| `shell` `dockerfiles` `python` | ShellCheck, Hadolint, Ruff |
| `workflows` | actionlint and zizmor: mistakes and weak spots in the pipeline itself |
| `rights` `alerts` `compose` | The rules at the public entry (OPA), the alerts of Prometheus, the files of Docker Compose |
| `manifests` | Builds everything that Argo CD installs. kubeconform: does Kubernetes know every field? Trivy: does a pod have more rights than it needs? |
| `infrastructure` | Trivy: weak spots in what Terraform creates |
| `secrets` | Gitleaks, in the whole history |
| `vulnerabilities` | Trivy: known weak spots in the packages of npm and Python |

Changes in `terraform/` have their [own tests](../terraform/README.md).

## On `main`: from the code to the image

1. The image is built and scanned. Only then it is pushed.
2. GitHub signs two statements: from which commit and by which workflow it was built, and what is in it (SBOM). Build and signature are in a
   [workflow of their own](../.github/workflows/image.yml), which is what [level 3 of SLSA](https://docs.github.com/actions/how-tos/secure-your-work/use-artifact-attestations/increase-security-rating) asks for.
3. Everybody can check both:

   ```bash
   gh attestation verify oci://ghcr.io/kobecode24/reconciliation-finops-engine/api-gateway:latest --repo kobecode24/reconciliation-finops-engine \
     --signer-workflow kobecode24/reconciliation-finops-engine/.github/workflows/image.yml
   ```
4. The cluster only starts images with a valid signature ([Kubernetes](../k8s/README.md)).

**A release** (`git tag v1.0.0`, then push the tag) builds nothing again: the images that passed everything get the name of the version. The release contains their digests,
their contents and check sums.

## Protection against bad packages

- **Everything has a fixed version**, and where it is possible a check sum too: GitHub actions, base images, the tools, npm and Python packages, Terraform providers.
- **Install scripts of npm packages do not run** ([dashboard/.npmrc](../dashboard/.npmrc)). Most attacks through npm in the last years used them.
- **Docker never looks for our own images on Docker Hub**, where anybody could offer one with the same name (`pull_policy: never`).
- **Every job has only the rights that it needs.** No password is stored on GitHub: the registry gets the token of the run, AWS a login that is valid for this one run.
- **[Dependabot](../.github/dependabot.yml) proposes newer versions** once a month, but only those that are at least a week old. Corrections of known weak spots
  come at once. Nothing is merged by itself.
- **[Every Monday](../.github/workflows/watch.yml)** packages and published images are scanned again, because new weak spots become known also when nobody changes the code.

By hand: a new major version of a container image (a database, Java, the monitoring), because the pipeline does not try all of them. The Maven image, because its name contains the version of Java. And what Dependabot does not know: the
charts in `k8s/operators/`, the versions of Kubernetes, MinIO and Terraform, and Ubuntu and Node.js in the workflows.

## Settings on GitHub

They are not part of the code, so somebody has to switch them on once.

| Where in *Settings* | What |
|---|---|
| Rules > Rulesets > New ruleset > Import | Both files from [.github/rulesets](../.github/rulesets): `main` only changes through a pull request with "CI passed", and a version is never moved |
| Actions > General | *Require actions to be pinned to a full-length commit SHA*, *Read repository contents* as the right of the token, approval for all outside contributors |
| Advanced Security | Dependabot alerts and security updates. **Only for a public repository:** secret protection with push protection, private vulnerability reporting |
| General > Releases | *Enable release immutability* |
| Environments > aws | Required reviewers, before Terraform changes anything |
| *Not in the settings of the repository:* your profile > Packages > each of the six images > Package settings | *Change visibility* to public. Until then nobody else can download an image or check its signature |

**These parts only run in a public repository**, because GitHub offers them free of charge only there: CodeQL ([what it does not report, and why](../.github/codeql/config.yml)),
the look at the new packages of a pull request and their licences ([code-scanning.yml](../.github/workflows/code-scanning.yml)), the
[Scorecard](../.github/workflows/scorecard.yml) of the OpenSSF, and the signed statements about the images.

## Left out on purpose

- **A second bot (Renovate), SonarQube Cloud, Codecov:** each needs an account and access at another company. SpotBugs, CodeQL and the limits for the coverage do the same here.
- **harden-runner**, which watches the network of a run: free of charge only for public repositories, and one more foreign program in every job.
- **The cluster and the failure tests:** four machines, databases and a model do not fit into a free runner. They run on a computer: [chaos report](chaos-report.md).
