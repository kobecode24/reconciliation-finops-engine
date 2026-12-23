#!/bin/bash
# The whole system in a Kubernetes cluster on this machine: k8s/cluster.sh up|down
# Needs Docker, kind, kubectl and about 10 GB of free memory. The first start takes about 15 minutes.
set -euo pipefail
cd "$(dirname "$0")/.."

services=(api-gateway reconciliation-worker audit-service notification-service)
kubectl() { command kubectl --context kind-finops "$@"; }

up() {
    kind get clusters 2>/dev/null | grep -qx finops || kind create cluster --config chaos/kind.yaml --wait 120s
    for service in "${services[@]}"; do
        docker build -q -t "finops/$service:local" -f "$service/Dockerfile" .
    done
    docker build -q -t finops/minio:local docker/minio
    for image in "${services[@]}" minio; do
        kind load docker-image --name finops "finops/$image:local"
    done
    # The scripts of the database and the Keycloak realm are outside of the k8s folder
    kubectl kustomize --load-restrictor LoadRestrictionsNone k8s/overlays/chaos | kubectl apply --server-side -f -
    # Server-side, because the dashboards are too large for the annotation that a normal apply writes
    kubectl apply --server-side -k k8s/overlays/local-monitoring
    for workload in $(kubectl get -n finops statefulset,deployment -o name); do
        kubectl rollout status -n finops "$workload" --timeout=15m
    done
    cat <<TEXT

API:        http://localhost:18080/api/v1
Keycloak:   http://localhost:18081 (admin / admin)
Grafana:    http://localhost:13000 (admin / admin)
Prometheus: http://localhost:19090
TEXT
}

case "${1:-}" in
    up) up ;;
    down) kind delete cluster --name finops ;;
    *) echo "k8s/cluster.sh up|down" >&2; exit 1 ;;
esac
