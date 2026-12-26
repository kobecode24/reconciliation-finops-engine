#!/usr/bin/env bash
# Looks for known weak spots in an image on this machine, and writes the list of its contents (SBOM):
# scripts/scan_image.sh finops/api-gateway:local sbom.json
set -euo pipefail
cd "$(dirname "$0")/.."
image=$1 sbom=$2

trivy() { docker compose --progress quiet -f tools/compose.yml run --rm -T trivy image --quiet --input target/image.tar "$@"; }

mkdir -p target
trap 'rm -f target/image.tar' EXIT
# Trivy gets a file, because with the socket of Docker it could do anything on this machine
docker save "$image" > target/image.tar
trivy --format cyclonedx > "$sbom"
trivy --scanners vuln --table-mode detailed --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1
