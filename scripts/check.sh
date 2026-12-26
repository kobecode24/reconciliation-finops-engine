#!/usr/bin/env bash
# Checks everything that needs no running system: scripts/check.sh, or only some: scripts/check.sh shell python
# The pipeline calls the same script, so what passes here passes there. Needs Docker, Python 3, and for "manifests" Kustomize 5
# and Helm. The other programs come from tools/compose.yml in fixed versions.
set -euo pipefail
cd "$(dirname "$0")/.."

# A registry can be away for a moment, and that is no reason for a red pipeline
get() {
    local try
    for try in 1 2 3; do
        docker compose --progress quiet -f tools/compose.yml pull --quiet --policy missing "$1" && return
        echo "$1 could not be downloaded, attempt $try of 3" >&2
        sleep $((try * 10))
    done
    return 1
}

tool() {
    get "$1"
    docker compose --progress quiet -f tools/compose.yml run --rm -T "$@"
}

# Broken links inside of the documents
links() { python3 scripts/check_links.py; }

# One version of an image in Docker Compose, the demo, Kubernetes and the tools
versions() { python3 scripts/check_versions.py; }

shell() {
    local file files=()
    while IFS= read -r file; do files+=("$file"); done < <(git ls-files '*.sh' .githooks)
    tool shellcheck -x "${files[@]}"
}

dockerfiles() {
    local file files=()
    while IFS= read -r file; do files+=("$file"); done < <(git ls-files '*Dockerfile')
    tool hadolint "${files[@]}"
}

# Mistakes and weak spots in the pipeline itself
workflows() {
    tool actionlint -color
    # With a token it also asks GitHub whether an action is known to be bad
    if [ -n "${GH_TOKEN:-}" ]; then
        tool zizmor --no-progress .github
    else
        (unset GH_TOKEN; tool zizmor --no-progress --offline .github) # an empty one is refused
    fi
}

python() { tool ruff check --no-cache .; }

# The rules at the public entry
rights() {
    tool opa check --strict opa
    tool opa test opa
}

alerts() { tool promtool test rules tests.yml; }

compose() {
    local file
    for file in docker-compose.yml demo/compose.yml tools/compose.yml; do
        docker compose -f "$file" config --quiet
    done
}

# Files that a script writes from another file
generated() {
    local before after
    before=$(git diff -- k8s monitoring | git hash-object --stdin)
    python3 monitoring/grafana/dashboards.py
    python3 k8s/platform/access.py
    python3 keycloak/realm.py
    after=$(git diff -- k8s monitoring | git hash-object --stdin)
    if [ "$before" != "$after" ]; then
        echo "These files were not up to date, they are now:"
        git diff --stat -- k8s monitoring
        return 1
    fi
}

build() { kustomize build --enable-helm --load-restrictor LoadRestrictionsNone "$1"; }

# Builds every application that Argo CD installs, then: does Kubernetes know all the fields, and are the pods safe?
manifests() {
    local folder out=target/manifests
    rm -rf "$out"
    mkdir -p "$out/own" "$out/others"
    for folder in k8s/overlays/*/{finops,monitoring,policies}/ k8s/overlays/local/gitea/; do
        build "$folder" > "$out/own/$(tr / - <<< "${folder%/}").yaml"
    done
    # Charts and manifests of other projects: only whether they can be built
    for folder in k8s/argocd/ k8s/cluster/calico/ k8s/operators/*/ k8s/overlays/*/operators/*/; do
        build "$folder" > "$out/others/$(tr / - <<< "${folder%/}").yaml"
    done
    tool kubeconform -strict -summary -kubernetes-version 1.36.0 -schema-location default \
        -schema-location 'https://raw.githubusercontent.com/datreeio/CRDs-catalog/949aa8790a8382b195262b7b0655f7c91989fb62/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json' "$out/own"
    tool trivy config --quiet --severity HIGH,CRITICAL --ignorefile config/trivyignore.yaml --table-mode detailed --exit-code 1 "$out/own"
}

# Weak spots in what Terraform creates at AWS. The modules of others only after "terraform init"
infrastructure() {
    tool trivy config --quiet --misconfig-scanners terraform --tf-vars terraform/environments/production.tfvars \
        --ignorefile terraform/.trivyignore --severity HIGH,CRITICAL --table-mode detailed --exit-code 1 terraform
}

# In the whole history
secrets() { tool gitleaks git --no-banner --redact .; }

# Known weak spots in the packages of npm and Python, if there is a fix. Those of Java are found in the finished images, which
# have the exact versions. From a pom.xml Trivy would ask Maven Central for each of them, and that soon answers "too many requests"
vulnerabilities() {
    tool trivy fs --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --table-mode detailed --exit-code 1 \
        --skip-files '**/pom.xml' --skip-dirs dashboard/node_modules .
}

all=(links versions shell dockerfiles workflows python rights alerts compose generated manifests infrastructure secrets vulnerabilities)
failed=()
for check in "${@:-${all[@]}}"; do
    [[ " ${all[*]} " == *" $check "* ]] || { echo "Unknown: $check. There are: ${all[*]}" >&2; exit 2; }
    # Not as "if output=...": inside of an "if" a mistake in the middle of a check would not stop it
    set +e
    output=$(set -e; "$check" 2>&1)
    result=$?
    set -e
    if [ $result -eq 0 ]; then
        echo "ok      $check"
    else
        echo "FAILED  $check"
        echo "$output"
        failed+=("$check")
    fi
done
[ ${#failed[@]} -eq 0 ] || { echo "Not ok: ${failed[*]}" >&2; exit 1; }
