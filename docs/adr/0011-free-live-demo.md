# ADR-0011: Free live demo through a Cloudflare tunnel

- **Status:** Accepted
- **Date:** 2026-12-27
- **Amends:** ADR-0002

## Context

ADR-0002 chose Oracle Cloud Always Free. Oracle's [FAQ](https://www.oracle.com/cloud/free/faq/) states that free trials are not available to individual customer accounts in Brazil, so the author cannot open the account. Any other always-on server for this setup costs money, and $0 is a hard requirement.

## Decision

- Run the published image with Docker Compose on the author's computer, exposed by a **Cloudflare quick tunnel** (`compose.demo.yaml`). It needs no account, domain or open router port, and provides HTTPS.
- Keep the Kubernetes deployment as the production design. CI deploys it to a real k3s on every change; the Terraform code stays as a validated but unapplied reference.

## Consequences

- ✅ Costs nothing and runs the same signed image, with the same container restrictions.
- ⚠️ Online only while the computer is on. The address changes whenever the tunnel is recreated, and Cloudflare offers quick tunnels for testing, without an uptime guarantee.
- ⚠️ The admin area is reachable from the internet, so Compose refuses to start without a password.
- ⚠️ ArgoCD, TLS issuance, CloudNativePG and backups remain unproven on a real server.
