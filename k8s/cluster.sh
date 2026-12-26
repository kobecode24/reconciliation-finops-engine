#!/bin/bash
# The whole platform in a Kubernetes cluster with four nodes on this machine, see k8s/README.md
#
#   k8s/cluster.sh up               everything. The first start takes about half an hour, most of it downloads
#   k8s/cluster.sh release [name]   builds one image or all of them from your working copy, and releases them
#   k8s/cluster.sh publish          releases changed settings without building anything
#   k8s/cluster.sh passwords        of the tools
#   k8s/cluster.sh down             deletes the cluster and its data
#
# Needs Docker, kind, kubectl, git and openssl, and about 14 GB of memory.
set -euo pipefail
cd "$(dirname "$0")/.."

images=(api-gateway reconciliation-worker audit-service notification-service dashboard data-synthesis-service minio)
mine=k8s/cluster/.local # keys and the copy of the repository that Argo CD reads. Not in Git
cosign=ghcr.io/sigstore/cosign/cosign:v3.1.7

kubectl() { command kubectl --context kind-finops "$@"; }
say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
secret() { kubectl get secret -n "$1" "$2" -o go-template="{{index .data \"$3\" | base64decode}}"; }

machines() {
    say "1/6 Four nodes, their network and a registry for our images"
    grep -qx finops <<<"$(kind get clusters 2>/dev/null)" || kind create cluster --config k8s/cluster/kind.yaml
    kubectl apply --server-side --force-conflicts -k k8s/cluster/calico >/dev/null
    docker inspect finops-registry >/dev/null 2>&1 ||
        docker run -d --name finops-registry --restart unless-stopped --network kind -p 127.0.0.1:5001:5000 \
            -v finops-registry:/var/lib/registry registry:2.8.3 >/dev/null
    for node in $(kind get nodes --name finops); do
        docker exec "$node" sh -c 'mkdir -p "/etc/containerd/certs.d/finops-registry:5000" &&
            printf "[host.\"http://finops-registry:5000\"]\n" > "/etc/containerd/certs.d/finops-registry:5000/hosts.toml"'
    done
    kubectl wait --for=condition=Ready node --all --timeout=10m >/dev/null
    # Both copies of the name service start on the machine that is ready first. If that one dies, nobody finds anybody
    # for 5 minutes. So: never on the same machine, and away from a dead one after 30 seconds
    kubectl patch deployment -n kube-system coredns -p '{"spec": {"template": {"spec": {
        "topologySpreadConstraints": [{"topologyKey": "kubernetes.io/hostname", "maxSkew": 1, "whenUnsatisfiable": "DoNotSchedule",
            "labelSelector": {"matchLabels": {"k8s-app": "kube-dns"}}, "matchLabelKeys": ["pod-template-hash"]}],
        "tolerations": [
            {"key": "CriticalAddonsOnly", "operator": "Exists"},
            {"key": "node-role.kubernetes.io/control-plane", "effect": "NoSchedule"},
            {"key": "node.kubernetes.io/not-ready", "operator": "Exists", "effect": "NoExecute", "tolerationSeconds": 30},
            {"key": "node.kubernetes.io/unreachable", "operator": "Exists", "effect": "NoExecute", "tolerationSeconds": 30}]}}}}' >/dev/null
    kubectl rollout status -n kube-system deployment/coredns --timeout=5m >/dev/null
}

# Builds an image, pushes it and signs its check sum. Prints the check sum
build() {
    local file=$1/Dockerfile folder=. tag=${TAG:-local}
    case $1 in
        minio) file=docker/minio/Dockerfile folder=docker/minio ;;
        dashboard | data-synthesis-service) folder=$1 ;;
    esac
    [ -n "${SKIP_BUILD:-}" ] || (cd "${SOURCE:-.}" && docker build -q -t "localhost:5001/finops/$1:$tag" -f "$file" "$folder" >/dev/null) || return
    local sum
    sum=$(docker push "localhost:5001/finops/$1:$tag" | grep -o 'sha256:[0-9a-f]*' | tail -1)
    [ -n "$sum" ] || return
    # Kyverno reads the older format of signatures. No public log, because the key is only for this cluster
    docker run --rm --network kind --user "$(id -u)" -e COSIGN_PASSWORD= -v "$PWD/$mine:/keys:ro" "$cosign" sign --yes \
        --key /keys/cosign.key --allow-http-registry --use-signing-config=false --new-bundle-format=false \
        --tlog-upload=false "finops-registry:5000/finops/$1@$sum" >/dev/null 2>&1 || return
    echo "$sum"
}

keys() {
    mkdir -p "$mine"
    [ -f "$mine/cosign.key" ] ||
        docker run --rm --user "$(id -u)" -e COSIGN_PASSWORD= -v "$PWD/$mine:/keys" -w /keys "$cosign" generate-key-pair >/dev/null 2>&1
}

release_images() {
    for image in "$@"; do
        printf '  %s ' "$image"
        sum=$(build "$image") || { echo "could not be built, stored or signed" >&2; exit 1; }
        echo "$sum"
        touch "$mine/images"
        sed -i.bak "/^$image /d" "$mine/images" && rm "$mine/images.bak"
        echo "$image $sum" >>"$mine/images"
    done
}

# Passwords that no operator makes. In AWS they come from the Secrets Manager
passwords() {
    for namespace in finops finops-monitoring kyverno gitea; do
        kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply --server-side -f - >/dev/null
    done
    new() { kubectl get secret -n "$1" "$2" >/dev/null 2>&1 || kubectl create secret generic -n "$@" >/dev/null; }
    new finops storage --from-literal=user=finops --from-literal=password="$(openssl rand -hex 16)"
    new finops redis --from-literal=password="$(openssl rand -hex 16)"
    new finops keycloak-audit-client --from-literal=password="$(openssl rand -hex 16)"
    new finops-monitoring monitoring-secrets --from-literal=grafana-admin-password="$(openssl rand -hex 12)" \
        --from-literal=slack-url=http://localhost:9/no-slack
    new gitea admin --from-literal=password="$(openssl rand -hex 12)"
    kubectl create configmap image-signing-key -n kyverno --from-file="$mine/cosign.pub" --dry-run=client -o yaml |
        kubectl apply --server-side -f - >/dev/null
}

git_server() {
    kubectl apply --server-side -k k8s/overlays/local/gitea >/dev/null
    kubectl rollout status -n gitea statefulset/gitea --timeout=10m >/dev/null
    kubectl exec -n gitea gitea-0 -- gitea admin user create --admin --username finops --email finops@example.org \
        --password "$(secret gitea admin password)" --must-change-password=false >/dev/null 2>&1 || true
}

# Puts your working copy, with the check sums of the images, into the Git server of the cluster
publish() {
    local password port=$((20000 + RANDOM % 10000)) url
    password=$(secret gitea admin password)
    url="http://finops:$password@localhost:$port"
    command kubectl --context kind-finops port-forward -n gitea service/gitea "$port:3000" >/dev/null &
    local forward=$!
    trap 'kill $forward 2>/dev/null || true' RETURN
    until curl -sf "$url/api/healthz" >/dev/null; do sleep 1; done
    if ! curl -sf "$url/api/v1/repos/finops/finops" >/dev/null; then
        curl -sf -X POST "$url/api/v1/user/repos" -H 'Content-Type: application/json' \
            -d '{"name": "finops", "default_branch": "main"}' >/dev/null
        curl -sf -X POST "$url/api/v1/repos/finops/finops/hooks" -H 'Content-Type: application/json' -d '{
            "type": "gitea", "active": true, "events": ["push"],
            "config": {"url": "http://argocd-server.argocd/api/webhook", "content_type": "json"}}' >/dev/null
    fi
    rm -rf "$mine/repository"
    timeout 120 git clone -q "$url/finops/finops.git" "$mine/repository" 2>/dev/null ||
        { echo "The Git server of the cluster does not answer, try again" >&2; exit 1; }
    # All of it, also what you have not committed yet
    find "$mine/repository" -mindepth 1 -maxdepth 1 -not -name .git -exec rm -rf {} +
    git ls-files -co --exclude-standard k8s opa monitoring docker/temporal | while read -r file; do
        [ ! -e "$file" ] || (mkdir -p "$mine/repository/$(dirname "$file")" && cp -p "$file" "$mine/repository/$file")
    done
    while read -r image sum; do
        sed -i.bak "s#\(name: finops/$image,.*\)newTag: local#\1digest: $sum#" "$mine/repository/k8s/overlays/local/finops/kustomization.yaml"
    done <"$mine/images"
    rm -f "$mine/repository/k8s/overlays/local/finops/kustomization.yaml.bak"
    (
        cd "$mine/repository"
        git add -A
        git diff --cached --quiet ||
            git -c user.name="cluster.sh" -c user.email=finops@example.org commit -q -m "${1:-Release}"
        git push -q origin HEAD:main
    )
}

wait_until_healthy() {
    local waiting start=$SECONDS
    while true; do
        waiting=$(kubectl get applications -n argocd -o json | python3 -c '
import json, sys
apps = json.load(sys.stdin)["items"]
print(" ".join(a["metadata"]["name"] for a in apps
      if a.get("status", {}).get("health", {}).get("status") != "Healthy" or a["status"]["sync"]["status"] != "Synced") if apps else "all")')
        [ -n "$waiting" ] || break
        [ $((SECONDS - start)) -lt 3600 ] || { echo "Not ready after an hour: $waiting" >&2; exit 1; }
        echo "  after $(((SECONDS - start) / 60)) min still starting: $waiting"
        sleep 20
    done
}

addresses() {
    cat <<TEXT

The certificate is made by your cluster, so the browser warns once per address.

  Dashboard   https://finops.localhost:8443            maker / maker123, checker / checker123, auditor / auditor123
  Argo CD     https://argocd.finops.localhost:8443     admin / $(secret argocd argocd-initial-admin-secret password)
  Git         https://git.finops.localhost:8443        finops / $(secret gitea admin password)
  Grafana     https://grafana.finops.localhost:8443    admin / $(secret finops-monitoring monitoring-secrets grafana-admin-password)
  Keycloak    https://login.finops.localhost:8443      $(secret finops keycloak-initial-admin username) / $(secret finops keycloak-initial-admin password)
  Workflows   https://temporal.finops.localhost:8443
  Mail        https://mail.finops.localhost:8443
TEXT
}

case "${1:-}" in
    up)
        machines
        say "2/6 Building and signing the images"
        keys
        release_images "${images[@]}"
        say "3/6 Passwords"
        passwords
        say "4/6 A Git server with this repository"
        git_server
        publish "First release"
        say "5/6 Argo CD, which installs everything else from there"
        kubectl apply --server-side --force-conflicts -k k8s/argocd >/dev/null
        for part in statefulset/argocd-application-controller deployment/argocd-{redis,repo-server,applicationset-controller}; do
            kubectl rollout status -n argocd "$part" --timeout=15m >/dev/null
        done
        kubectl apply --server-side -f k8s/overlays/local/apps.yaml >/dev/null
        say "6/6 Waiting until everything is healthy"
        wait_until_healthy
        addresses
        ;;
    release)
        shift
        release_images "${@:-${images[@]}}"
        publish "Release of ${*:-all images}"
        ;;
    publish) publish "Changed settings" ;;
    image) TAG=proof build "$2" ;; # for k8s/prove.py: from the folder in SOURCE, without a release
    passwords) addresses ;;
    down)
        kind delete cluster --name finops
        docker rm -f finops-registry >/dev/null 2>&1 || true
        ;;
    *)
        sed -n '2,10s/^# \{0,1\}//p' "$0" >&2
        exit 1
        ;;
esac
