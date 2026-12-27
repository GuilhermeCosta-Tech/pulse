#!/usr/bin/env bash
# Creates the Secrets Pulse needs in production. Run once per cluster; safe to run again.
# Values come from environment variables, never from arguments (visible in process lists) or git:
#
#   BACKUP_ACCESS_KEY_ID, BACKUP_SECRET_KEY, BACKUP_REGION   required (OCI "Customer Secret Key")
#   TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID                     optional
#   DISCORD_WEBHOOK_URL                                      optional
#
# The admin password is generated once and can be read with the command printed at the end.
set -euo pipefail

CONTEXT="${KUBE_CONTEXT:?set KUBE_CONTEXT explicitly, so this never runs against the wrong cluster}"
NS=pulse
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
k() { kubectl --context "$CONTEXT" "$@"; }

: "${BACKUP_ACCESS_KEY_ID:?}" "${BACKUP_SECRET_KEY:?}" "${BACKUP_REGION:?}"

# $1 = name; stdin = KEY=value lines
apply_secret() {
  k -n "$NS" create secret generic "$1" --from-env-file=/dev/stdin --dry-run=client -o yaml \
    | k apply -f - >/dev/null
  echo "    $1"
}

k apply -f "$ROOT/deploy/base/namespace.yaml" >/dev/null
echo "==> Secrets in namespace $NS ($CONTEXT)"
if ! k -n "$NS" get secret pulse-admin >/dev/null 2>&1; then
  printf 'password=%s\n' "$(openssl rand -hex 24)" | apply_secret pulse-admin
fi
printf 'ACCESS_KEY_ID=%s\nACCESS_SECRET_KEY=%s\nREGION=%s\n' \
  "$BACKUP_ACCESS_KEY_ID" "$BACKUP_SECRET_KEY" "$BACKUP_REGION" | apply_secret pulse-backup-s3
if [[ -n "${TELEGRAM_BOT_TOKEN:-}" ]]; then
  printf 'bot-token=%s\nchat-id=%s\n' "$TELEGRAM_BOT_TOKEN" "${TELEGRAM_CHAT_ID:?}" | apply_secret pulse-telegram
fi
if [[ -n "${DISCORD_WEBHOOK_URL:-}" ]]; then
  printf 'webhook-url=%s\n' "$DISCORD_WEBHOOK_URL" | apply_secret pulse-discord
fi

echo "Admin password: kubectl --context $CONTEXT -n $NS get secret pulse-admin -o jsonpath='{.data.password}' | base64 -d"
