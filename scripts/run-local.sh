#!/usr/bin/env bash
# Starts (or stops) every service on the host with the "local" profile, against deploy/docker-compose.yml.
#
#   docker compose -f deploy/docker-compose.yml up -d     # infrastructure first
#   scripts/run-local.sh start      # builds the jars when missing, starts 5 services, waits for readiness
#   scripts/run-local.sh status
#   scripts/run-local.sh stop
#
# Logs: logs/<service>.log. JVM heap per service: HEAP (default 384m).
set -euo pipefail

cd "$(dirname "$0")/.."
SERVICES=(mock-service audience-service campaign-service reach-service marketing-gateway)
declare -A PORTS=([marketing-gateway]=8080 [campaign-service]=8081 [audience-service]=8082 [reach-service]=8083
                  [mock-service]=8089)
HEAP="${HEAP:-384m}"
mkdir -p logs

jar_of() { ls "$1"/target/"$1"-*.jar 2>/dev/null | head -1; }

ready() { curl -fsS "http://localhost:${PORTS[$1]}/actuator/health/readiness" >/dev/null 2>&1; }

start() {
  for service in "${SERVICES[@]}"; do
    if [[ -z "$(jar_of "$service")" ]]; then
      ./mvnw -B -q -DskipTests package
      break
    fi
  done
  for service in "${SERVICES[@]}"; do
    if ready "$service"; then
      echo "$service already running on ${PORTS[$service]}"
      continue
    fi
    echo "starting $service on ${PORTS[$service]}"
    nohup java "-Xmx${HEAP}" -Duser.timezone=UTC -jar "$(jar_of "$service")" --spring.profiles.active=local \
      > "logs/$service.log" 2>&1 &
    echo $! > "logs/$service.pid"
  done
  for service in "${SERVICES[@]}"; do
    for _ in $(seq 1 90); do
      if ready "$service"; then
        echo "$service ready"
        continue 2
      fi
      sleep 2
    done
    echo "$service did not become ready; see logs/$service.log" >&2
    exit 1
  done
}

stop() {
  for service in "${SERVICES[@]}"; do
    if [[ -f "logs/$service.pid" ]]; then
      kill "$(cat "logs/$service.pid")" 2>/dev/null && echo "stopped $service" || true
      rm -f "logs/$service.pid"
    fi
  done
}

status() {
  for service in "${SERVICES[@]}"; do
    if ready "$service"; then echo "$service UP (${PORTS[$service]})"; else echo "$service DOWN"; fi
  done
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  status) status ;;
  *) echo "usage: $0 start|stop|status" >&2; exit 1 ;;
esac
