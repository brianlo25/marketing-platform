#!/usr/bin/env bash
# Builds the container images of every service (ADR-0010) and optionally loads them into a local cluster.
#
#   scripts/build-images.sh              # mvn package + docker build, tags marketing/<module>:local
#   scripts/build-images.sh --kind       # ... and kind load docker-image
#   scripts/build-images.sh --minikube   # ... and minikube image load
#   SKIP_MAVEN=1 scripts/build-images.sh # reuse the jars already in */target
set -euo pipefail

cd "$(dirname "$0")/.."
MODULES=(marketing-gateway campaign-service audience-service reach-service mock-service)
TAG="${TAG:-local}"
LOAD="${1:-}"

if [[ -z "${SKIP_MAVEN:-}" ]]; then
  ./mvnw -B -q -DskipTests package
fi

for module in "${MODULES[@]}"; do
  image="marketing/${module}:${TAG}"
  echo "==> ${image}"
  docker build -q -f deploy/docker/Dockerfile --build-arg "MODULE=${module}" -t "${image}" .
  case "${LOAD}" in
    --kind) kind load docker-image "${image}" ;;
    --minikube) minikube image load "${image}" ;;
    "") ;;
    *) echo "unknown option ${LOAD} (use --kind or --minikube)" >&2; exit 1 ;;
  esac
done
echo "images built: ${MODULES[*]} (tag ${TAG})"
