#!/usr/bin/env bash
# Smoke-tests a Pulse container image under production-like constraints:
# read-only root filesystem, non-root user, no Linux capabilities, 512 MiB memory limit.
# Verifies that it starts against PostgreSQL, serves the API and status page, and shuts down
# gracefully on SIGTERM within the Kubernetes default grace period.
#
# Usage: scripts/smoke-test.sh <image>
set -euo pipefail
# Checks use 'grep ... >/dev/null', not 'grep -q': -q exits at the first match, and with pipefail
# the command still writing to the pipe then fails the check.

IMAGE="${1:?usage: $0 <image>}"
RUN_ID="pulse-smoke-$$"
NETWORK="$RUN_ID"
DB="$RUN_ID-db"
APP="$RUN_ID-app"
DB_PASSWORD="$(openssl rand -hex 16)" # throwaway, generated per run
ADMIN_PASSWORD="$(openssl rand -hex 16)"

cleanup() {
  docker rm -f "$APP" "$DB" >/dev/null 2>&1 || true
  docker network rm "$NETWORK" >/dev/null 2>&1 || true
}
trap cleanup EXIT

fail() {
  echo "FAIL: $*" >&2
  echo "--- app logs ---" >&2
  docker logs "$APP" 2>&1 | tail -50 >&2 || true
  exit 1
}

echo "==> Image: $IMAGE"
user="$(docker image inspect --format '{{.Config.User}}' "$IMAGE")"
[[ -n "$user" && "$user" != "0" && "$user" != root* ]] || fail "image runs as root (User='$user')"
echo "    user: $user"

docker network create "$NETWORK" >/dev/null
docker run -d --name "$DB" --network "$NETWORK" \
  -e POSTGRES_DB=pulse -e POSTGRES_USER=pulse -e POSTGRES_PASSWORD="$DB_PASSWORD" \
  postgres:18-alpine >/dev/null
for _ in $(seq 1 30); do
  docker exec "$DB" pg_isready -U pulse -d pulse -q && break
  sleep 1
done

echo "==> Starting app (read-only rootfs, cap-drop ALL, 512 MiB)"
docker run -d --name "$APP" --network "$NETWORK" -p 127.0.0.1::8080 \
  --read-only --tmpfs /tmp:rw,size=64m \
  --cap-drop ALL --security-opt no-new-privileges \
  --memory 512m \
  -e PULSE_DB_URL="jdbc:postgresql://$DB:5432/pulse" \
  -e PULSE_DB_USER=pulse -e PULSE_DB_PASSWORD="$DB_PASSWORD" \
  -e PULSE_ADMIN_PASSWORD="$ADMIN_PASSWORD" \
  "$IMAGE" >/dev/null
PORT="$(docker port "$APP" 8080/tcp | head -1 | cut -d: -f2)"
BASE="http://127.0.0.1:$PORT"

started=$(date +%s)
until curl -sf "$BASE/actuator/health/readiness" | grep '"UP"' >/dev/null; do
  [[ "$(docker inspect -f '{{.State.Running}}' "$APP")" == "true" ]] || fail "container exited during startup"
  (( $(date +%s) - started < 90 )) || fail "not ready within 90 s"
  sleep 1
done
echo "    ready in $(( $(date +%s) - started )) s"

echo "==> Checking endpoints"
curl -sf "$BASE/actuator/health/liveness" | grep '"UP"' >/dev/null || fail "liveness not UP"
curl -sf "$BASE/" | grep 'Pulse status' >/dev/null || fail "status page not served"
code="$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/monitors")"
[[ "$code" == "401" ]] || fail "GET /api/monitors without credentials returned $code"
code="$(curl -s -o /dev/null -w '%{http_code}' -u "admin:$ADMIN_PASSWORD" -X POST "$BASE/api/monitors" \
  -H 'Content-Type: application/json' -d '{"name":"Smoke","url":"https://example.com"}')"
[[ "$code" == "201" ]] || fail "POST /api/monitors returned $code"
# The status snapshot is cached (15 s) and fed by async events, so the new monitor appears eventually.
deadline=$(( $(date +%s) + 30 ))
until curl -sf "$BASE/api/status" | grep '"Smoke"' >/dev/null; do
  (( $(date +%s) < deadline )) || fail "monitor missing from /api/status after 30 s"
  sleep 1
done
curl -sI "$BASE/" | grep -i '^content-security-policy:' >/dev/null || fail "CSP header missing"

echo "==> Graceful shutdown (SIGTERM)"
stop_started=$(date +%s)
docker stop --time 30 "$APP" >/dev/null
stop_seconds=$(( $(date +%s) - stop_started ))
(( stop_seconds < 25 )) || fail "shutdown took ${stop_seconds}s (grace period is 30 s)"
docker logs "$APP" 2>&1 | grep -i 'graceful shutdown complete' >/dev/null || fail "no graceful shutdown in logs"
echo "    stopped in ${stop_seconds}s"

echo "OK: $IMAGE passed the smoke test"
