#!/usr/bin/env bash
#
# Build the current working tree into the production Docker image and publish
# it to the local Compose stack.
#
# Usage:
#   ./deploy.sh              build the image and start/update the stack
#   ./deploy.sh logs         follow the gateway logs
#   ./deploy.sh status       show the Compose stack status
#   ./deploy.sh restart      recreate the gateway from the current image
#   ./deploy.sh stop         stop the stack, keep containers and database files
#   ./deploy.sh down         remove containers and network, keep database files
#   ./deploy.sh help         show this help

set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_DIR"

GATEWAY_SERVICE="payment-gateway"
GATEWAY_URL="${GATEWAY_URL:-http://localhost:9090}"
DATA_DIR="${POSTGRES_DATA_DIR:-./data/postgres}"

log() {
  printf '==> %s\n' "$*"
}

die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

usage() {
  sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'
}

require_docker() {
  command -v docker >/dev/null 2>&1 || die "docker is required"
  docker compose version >/dev/null 2>&1 || die "docker compose v2 is required"
}

ensure_data_dir() {
  # The PostgreSQL image fixes ownership of PGDATA on startup (its entrypoint
  # briefly runs as root), so the host directory only has to exist.
  mkdir -p "$DATA_DIR"
}

wait_until_ready() {
  command -v curl >/dev/null 2>&1 || return 0
  local url="${GATEWAY_URL}/openapi/payment-gateway.yaml"
  log "Waiting for ${GATEWAY_URL}"
  for _ in $(seq 1 30); do
    if curl -fsS -o /dev/null "$url" 2>/dev/null; then
      log "Gateway is ready"
      return 0
    fi
    sleep 2
  done
  log "Gateway did not answer within 60s; run './deploy.sh logs' to inspect it"
}

start_stack() {
  require_docker
  if [[ -z "${PAYMENT_OUTBOX_ENCRYPTION_KEY:-}" ]] \
      && ! grep -Eq '^PAYMENT_OUTBOX_ENCRYPTION_KEY=.+$' .env 2>/dev/null; then
    die "Set PAYMENT_OUTBOX_ENCRYPTION_KEY in the environment or a private .env file"
  fi
  ensure_data_dir

  log "Building ${GATEWAY_SERVICE} from the current working tree"
  docker compose build "$GATEWAY_SERVICE"

  log "Starting the stack"
  docker compose up -d --remove-orphans
  wait_until_ready

  printf '\nGateway:    %s\n' "$GATEWAY_URL"
  printf 'Swagger UI: %s/swagger-ui/index.html\n' "$GATEWAY_URL"
  printf 'OpenAPI:    %s/openapi/payment-gateway.yaml\n' "$GATEWAY_URL"
  printf 'Logs:       ./deploy.sh logs\n'
}

case "${1:-up}" in
  up)
    start_stack
    ;;
  logs)
    require_docker
    docker compose logs -f --tail=100 "$GATEWAY_SERVICE"
    ;;
  status)
    require_docker
    docker compose ps
    ;;
  restart)
    require_docker
    ensure_data_dir
    docker compose up -d --force-recreate "$GATEWAY_SERVICE"
    wait_until_ready
    ;;
  stop)
    require_docker
    docker compose stop
    ;;
  down)
    require_docker
    docker compose down
    ;;
  help | -h | --help)
    usage
    ;;
  *)
    usage
    die "unknown command: $1"
    ;;
esac
