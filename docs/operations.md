# Operations

## Free live demo

Needs only Docker. The demo is online while the computer is on and awake.

1. Create a file named `.env` next to `compose.demo.yaml` (git ignores it) with two long random values:
   ```
   DEMO_DB_PASSWORD=...
   PULSE_ADMIN_PASSWORD=...
   ```
   Optional: `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID`, `DISCORD_WEBHOOK_URL`.
2. Start it, then read the public address from the log:
   ```bash
   docker compose -f compose.demo.yaml --profile public up -d
   docker compose -f compose.demo.yaml logs tunnel
   ```
3. Stop it with `docker compose -f compose.demo.yaml --profile public down`. Data is kept; the next start gets a new address.

To update, change the image tag in `compose.demo.yaml` to the one in the CI summary. PostgreSQL applies `DEMO_DB_PASSWORD` only on the first start, so do not change it later.

## First production deployment

Status: this configuration is validated (schemas, `terraform validate`), but it has **not been applied to a real cloud account yet**. Expect to adjust details on the first run.

You need: an Oracle Cloud account, the `oci` CLI (`oci setup config`), Terraform, `kubectl`, and a [DuckDNS](https://www.duckdns.org) name. The GitHub repository and the GHCR package must be public, otherwise ArgoCD and k3s need credentials.

1. **Create the server.** Check Oracle's current Always Free limits before changing `ocpus` or `memory_gb`.
   ```bash
   cd infra/terraform
   cp terraform.tfvars.example terraform.tfvars   # fill in
   terraform init && terraform apply
   ```
   If it fails with "Out of host capacity", try another `availability_domain_index` or try later.
2. **DNS.** Point the DuckDNS name to the `public_ip` output.
3. **Fill in every `CHANGE-ME`** (`grep -rn CHANGE-ME deploy/overlays/prod`): the host name, the backup endpoint (`terraform output backup_endpoint`) and the image tag from the CI summary on `main`. Merge to `main`.
4. **Connect.** Copy `/etc/rancher/k3s/k3s.yaml` from the server (it needs `sudo`) to a local kubeconfig, and name its context `pulse-prod`. Open the tunnel printed by `terraform output ssh_tunnel`.
5. **Secrets.** In the OCI console, create a *Customer Secret Key* for your user, then:
   ```bash
   export KUBE_CONTEXT=pulse-prod BACKUP_ACCESS_KEY_ID=... BACKUP_SECRET_KEY=... BACKUP_REGION=...
   scripts/prod-secrets.sh
   ```
6. **Check.** `kubectl -n argocd get applications` should become `Synced`/`Healthy`, and `kubectl -n pulse get certificate` ready.

Optional metrics: create the Secret `grafana-cloud` in namespace `pulse` with `GRAFANA_CLOUD_URL`, `GRAFANA_CLOUD_USER` and `GRAFANA_CLOUD_TOKEN`, then apply `deploy/argocd/optional/alloy.yaml`.

## Releasing and rolling back

Change `newTag` in `deploy/overlays/prod/kustomization.yaml` through a pull request; revert the commit to roll back. ArgoCD applies it. Migrations are never rolled back, which is why they must be compatible (below).

## Database migrations without downtime

During a rollout the old and the new version use the same schema. So every migration must work with the version already running:

- **Add** columns as nullable or with a default, and tables freely.
- **Rename or remove** in two releases: first stop using the old name, then drop it.
- **Indexes** on large tables: `CREATE INDEX CONCURRENTLY`, alone in its file (see `V8`).
- Never edit a migration that was already applied.

## When something fails

| What fails | What happens | Verified by |
|---|---|---|
| Database down | Status page serves its last snapshot, the API returns 500, probing resumes by itself. Probes meanwhile are lost | `DatabaseOutageIT` |
| Chat API down | Retried with backoff for up to 12 attempts, then given up (`PulseAlertLost`) | `DeliveryServiceIT`, `IncidentFlowIT` |
| Replica dies while sending an alert | Another one takes over when the 1-minute lease ends; a duplicate is possible | `DeliveryServiceIT` |
| Replica dies after claiming a probe | That probe is skipped until the next interval | Design (ADR-0004) |
| Traffic spike on the page | Served from memory, probing unaffected | `load/pulse.js` |
| Server lost | Recreate with Terraform, restore the database from Object Storage | **Not tested yet** |

Practise the restore once before relying on the backups: [CloudNativePG recovery](https://cloudnative-pg.io/docs/).

## Load test

```bash
java load/StubTarget.java                       # terminal 1
# terminal 2: Pulse with PULSE_PROBING_ALLOW_PRIVATE_TARGETS=true and PULSE_ADMIN_PASSWORD set
k6 run -e ADMIN_PASSWORD=... load/pulse.js      # terminal 3
```
