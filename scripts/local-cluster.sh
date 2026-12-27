#!/usr/bin/env bash
# Deploys Pulse to a local Kubernetes cluster and verifies its production properties.
#
#   scripts/local-cluster.sh up     build the image, create the secrets, apply deploy/overlays/local
#   scripts/local-cluster.sh test   API/page checks, zero-downtime rollout, NetworkPolicy egress rules
#   scripts/local-cluster.sh down   delete the pulse namespace
#
# Always targets an explicit context (KUBE_CONTEXT, default "colima"), never the current one.
# LOCAL_BASE_IMAGE overrides the image base (e.g. eclipse-temurin:21-jre) where gcr.io is unreachable.
# SKIP_BUILD=1 uses an already available pulse:local image (CI builds and imports it beforehand).
set -euo pipefail

CONTEXT="${KUBE_CONTEXT:-colima}"
NS=pulse
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUSYBOX="${BUSYBOX_IMAGE:-busybox:1.37}"

k() { kubectl --context "$CONTEXT" "$@"; }
log() { printf '==> %s\n' "$*"; }
fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }

up() {
  if [[ "${SKIP_BUILD:-0}" == "1" ]]; then
    log "Using existing image pulse:local"
  else
    build_image
  fi
  deploy
}

build_image() {
  log "Building image pulse:local"
  local base_args=()
  [[ -n "${LOCAL_BASE_IMAGE:-}" ]] && base_args+=("-Dimage.base=$LOCAL_BASE_IMAGE")
  (cd "$ROOT/app" && ./mvnw -B -q -DskipTests package jib:dockerBuild "${base_args[@]}" \
    -Djib.from.platforms="linux/$(uname -m | sed 's/x86_64/amd64/;s/aarch64/arm64/')" -Djib.to.image=pulse:local)
}

deploy() {
  log "Applying namespace and database secret (random password, created once)"
  k apply -f "$ROOT/deploy/base/namespace.yaml" >/dev/null
  if ! k -n "$NS" get secret pulse-db-app >/dev/null 2>&1; then
    k -n "$NS" create secret generic pulse-db-app \
      --from-literal=host=pulse-db-rw --from-literal=dbname=pulse --from-literal=username=pulse \
      --from-literal=password="$(openssl rand -hex 24)" >/dev/null
  fi
  if ! k -n "$NS" get secret pulse-admin >/dev/null 2>&1; then
    k -n "$NS" create secret generic pulse-admin --from-literal=password="$(openssl rand -hex 24)" >/dev/null
  fi

  log "Applying deploy/overlays/local"
  k apply -k "$ROOT/deploy/overlays/local"
  k -n "$NS" rollout status statefulset/pulse-db --timeout=180s
  k -n "$NS" rollout restart deployment/pulse >/dev/null # pick up a rebuilt pulse:local
  k -n "$NS" rollout status deployment/pulse --timeout=300s
}

# Runs a short-lived busybox pod that satisfies the "restricted" Pod Security Standard.
# $1 = pod name, $2 = extra labels (JSON object), $3 = shell script to run.
run_probe_pod() {
  local name="$1" labels="$2" script="$3"
  k -n "$NS" delete pod "$name" --ignore-not-found --wait >/dev/null
  k -n "$NS" apply -f - >/dev/null <<EOF
apiVersion: v1
kind: Pod
metadata:
  name: $name
  labels: $labels
spec:
  restartPolicy: Never
  automountServiceAccountToken: false
  securityContext:
    runAsNonRoot: true
    runAsUser: 65534
    seccompProfile: { type: RuntimeDefault }
  containers:
    - name: probe
      image: $BUSYBOX
      imagePullPolicy: IfNotPresent
      command: ["sh", "-c", $(printf '%s' "$script" | python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))')]
      securityContext:
        allowPrivilegeEscalation: false
        capabilities: { drop: ["ALL"] }
EOF
  k -n "$NS" wait --for=condition=Ready "pod/$name" --timeout=60s >/dev/null 2>&1 || true
}

wait_for_pod_exit() {
  local name="$1" timeout="${2:-120}"
  local deadline=$(( $(date +%s) + timeout ))
  until [[ "$(k -n "$NS" get pod "$name" -o jsonpath='{.status.phase}')" =~ ^(Succeeded|Failed)$ ]]; do
    (( $(date +%s) < deadline )) || fail "pod $name did not finish in ${timeout}s"
    sleep 1
  done
}

test_api() {
  log "API and status page through the Service"
  local ready
  ready="$(k -n "$NS" get deployment pulse -o jsonpath='{.status.readyReplicas}')"
  [[ "$ready" == "2" ]] || fail "expected 2 ready replicas, got '$ready'"
  local auth # the pod gets the header, not the password: busybox wget has no --user option
  auth="Basic $(printf 'admin:%s' "$(k -n "$NS" get secret pulse-admin -o jsonpath='{.data.password}' | base64 -d)" \
    | base64 | tr -d '\n')"
  run_probe_pod api-check '{}' "AUTH='$auth'"'
    set -e
    wget -qO- http://pulse/actuator/health/readiness | grep -q "\"UP\""
    wget -qO- http://pulse/ | grep -q "Pulse status"
    if wget -qO- http://pulse/api/monitors; then echo "API is open without credentials"; exit 1; fi
    wget -qO- --header "Content-Type: application/json" --header "Authorization: $AUTH" \
      --post-data "{\"name\":\"In-cluster\",\"url\":\"https://example.com\"}" http://pulse/api/monitors | grep -q "In-cluster"
    echo API_OK'
  wait_for_pod_exit api-check
  k -n "$NS" logs api-check | grep API_OK >/dev/null || { k -n "$NS" logs api-check; fail "API checks"; }
  k -n "$NS" delete pod api-check --wait=false >/dev/null
  echo "    2 replicas ready, page served, API requires credentials, monitor created"
}

test_zero_downtime() {
  log "Zero-downtime rollout: request every 100 ms during 'rollout restart'"
  run_probe_pod traffic '{}' '
    ok=0; failed=0
    while [ ! -f /tmp/stop ]; do
      if wget -q -T 2 -O /dev/null http://pulse/actuator/health/readiness; then ok=$((ok+1)); else failed=$((failed+1)); fi
      sleep 0.1
    done
    echo "RESULT ok=$ok failed=$failed"'
  sleep 3
  k -n "$NS" rollout restart deployment/pulse >/dev/null
  k -n "$NS" rollout status deployment/pulse --timeout=300s >/dev/null
  sleep 3
  k -n "$NS" exec traffic -- touch /tmp/stop
  wait_for_pod_exit traffic 30
  local result
  result="$(k -n "$NS" logs traffic | grep RESULT)"
  k -n "$NS" delete pod traffic --wait=false >/dev/null
  echo "    $result"
  [[ "$result" =~ failed=0$ ]] || fail "requests failed during the rollout"
}

# Runs the same egress checks from a pod with the app's labels (subject to the NetworkPolicy) and
# from an unlabelled control pod. A target only counts as "blocked by policy" if the control pod
# CAN reach it; otherwise it is simply unreachable and the check proves nothing.
test_network_policy() {
  log "NetworkPolicy: egress from an app-labelled pod vs an unlabelled control pod"
  local api_ip node_ip script
  api_ip="$(k get service kubernetes -n default -o jsonpath='{.spec.clusterIP}')"
  node_ip="$(k get node -o jsonpath='{.items[0].status.addresses[?(@.type=="InternalIP")].address}')"
  script="
    check() { if nc -z -w 3 \$2 \$3 2>/dev/null; then echo \"\$1 open\"; else echo \"\$1 blocked\"; fi; }
    check database pulse-db-rw 5432
    check public-internet 1.1.1.1 443
    check kubernetes-api $api_ip 443
    check node $node_ip 10250
    check cloud-metadata 169.254.169.254 80"
  run_probe_pod egress-app '{"app.kubernetes.io/name": "pulse"}' "$script"
  run_probe_pod egress-control '{}' "$script"
  wait_for_pod_exit egress-app 60
  wait_for_pod_exit egress-control 60
  local app control
  app="$(k -n "$NS" logs egress-app)"
  control="$(k -n "$NS" logs egress-control)"
  k -n "$NS" delete pod egress-app egress-control --wait=false >/dev/null

  grep -q 'database open' <<<"$app" || fail "app cannot reach its database"
  grep -q 'public-internet open' <<<"$app" || fail "app cannot reach the internet (probes would fail)"
  local target verified=0
  for target in kubernetes-api node cloud-metadata; do
    if grep -q "$target open" <<<"$app"; then
      fail "app can reach $target"
    elif grep -q "$target open" <<<"$control"; then
      echo "    $target: blocked by policy (reachable without it)"
      verified=$((verified + 1))
    else
      echo "    $target: unreachable here even without the policy (not verifiable on this cluster)"
    fi
  done
  echo "    database: open, public internet: open"
  (( verified > 0 )) || fail "no target proves the NetworkPolicy is enforced on this cluster"
}

case "${1:-}" in
  up) up ;;
  test) test_api; test_zero_downtime; test_network_policy; echo "OK: all local cluster checks passed" ;;
  down) k delete namespace "$NS" --ignore-not-found ;;
  *) echo "usage: $0 up|test|down" >&2; exit 2 ;;
esac
