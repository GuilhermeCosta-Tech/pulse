# ADR-0002: k3s on Oracle Cloud Always Free instead of managed Kubernetes

- **Status:** Accepted as the production design; not applied, see [ADR-0011](0011-free-live-demo.md)
- **Date:** 2026-12-07

## Context

Requirements: real Kubernetes, a public URL, and **$0/month with no expiry**.

| Option | Monthly cost | Notes |
|---|---|---|
| AWS EKS | ~US$73 control plane + nodes | Free tier is time-limited credits |
| GKE Autopilot / AKS | Free control plane tiers exist, but nodes are billed | Not $0 long-term |
| Oracle Cloud Always Free + k3s | US$0 | ARM VM up to 4 OCPU / 24 GB, no expiry |
| Local only (kind/k3d) | US$0 | No public URL |

## Decision

Run **k3s on a single Oracle Cloud Always Free Ampere A1 VM** (4 OCPU / 24 GB), provisioned with Terraform. Use k3d locally with the same manifests for development.

## Consequences

- ✅ Real Kubernetes API, Ingress, TLS and GitOps at zero cost.
- ✅ Infrastructure as code makes the cluster reproducible; Postgres backups go to Object Storage.
- ⚠️ Single node: no node-level HA. Acceptable for a portfolio; a second node (2+2 OCPU) is a stretch goal.
- ⚠️ A1 capacity can be scarce in some regions, and idle Always Free VMs may be reclaimed. Mitigations: choose the home region carefully, keep steady load (probes), optionally upgrade to Pay-As-You-Go with a US$1 budget alert.
- ⚠️ Images must be built for **arm64**.
