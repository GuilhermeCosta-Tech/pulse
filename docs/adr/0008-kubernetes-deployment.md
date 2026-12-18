# ADR-0008: Kubernetes deployment — hardened by default, verified on a real cluster

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

Pulse will run on a single-node k3s cluster (Oracle Cloud ARM, M5b). Before any cloud exists, the manifests must be developed and verified locally, and every change to them must be verified in CI. The app fetches user-supplied URLs, so it is an attractive SSRF pivot inside a cluster.

## Decisions

- **Kustomize: `deploy/base` + overlays.**
  - `base` holds everything app-related.
  - Overlays provide the image reference and the database (`local` now, `prod` in M5b).
- **A database contract instead of a database in `base`.** The app needs the Service `pulse-db-rw` and the Secret `pulse-db-app` (`host`, `dbname`, `username`, `password`); NetworkPolicies select DB pods by `cnpg.io/cluster: pulse-db`.
  - This is exactly what **CloudNativePG** creates for a cluster named `pulse-db`, so production uses the operator.
  - Locally, a plain StatefulSet from the official Docker Hub image mimics the contract. That keeps the development machine free of trust-store changes, since its network intercepts TLS to `ghcr.io`, where CloudNativePG images live.
  - The app manifests are byte-for-byte the same in both environments; only the DB implementation differs.
- **Restricted by default.**
  - The namespace enforces the **`restricted` Pod Security Standard**.
  - Pods run as non-root with a read-only root filesystem, all capabilities dropped and `RuntimeDefault` seccomp.
  - No service-account token is mounted, and `/tmp` is the only writable path.
- **Zero-downtime operations.**
  - Two replicas, `maxUnavailable: 0`, and a PodDisruptionBudget with `minAvailable: 1`.
  - Startup, liveness and readiness probes on the actuator health groups.
  - A native `preStop` sleep: the distroless image has no shell, so the kubelet itself waits while endpoints update. Spring's graceful shutdown then drains in-flight requests.
- **Memory limit, no CPU limit.** CPU limits throttle the JVM (startup, GC) without benefit on a node we fully own. The memory limit bounds the pod, and the heap is sized from it.
- **NetworkPolicy as the second SSRF layer.**
  - The app's own `TargetAddressPolicy` is the first layer.
  - The NetworkPolicy allows egress only to DNS, the database, and public IPs (private, CGNAT, link-local/metadata and loopback ranges excepted).
  - Ingress is allowed only on 8080, and the database accepts connections only from the app.
- **Verified, not assumed.** `scripts/local-cluster.sh test` runs against the real cluster:
  - API and page through the Service, with 2 ready replicas.
  - A **rollout restart under traffic**: an in-cluster client sends a request every 100 ms, and zero failures are allowed.
  - **Egress checks with a control group**: the same probes run from an app-labelled pod and from an unlabelled pod. A target counts as "blocked by policy" only if the control pod can reach it; otherwise the check is reported as not verifiable instead of passing silently.
- **Every PR runs it.** CI creates a k3d cluster with the production k3s version (k3d binary verified by SHA-256), imports the freshly built distroless image, deploys it and runs the same tests.

## Results (local, k3s v1.35)

- Pods admitted under `restricted` with no warnings; deployed and ready in ~26 s.
- Rollout restart under traffic: **133 requests, 0 failures**.
- Kubernetes API and kubelet: reachable from the control pod, **blocked for the app**. Database and public internet: open.
- Metadata endpoint: no such endpoint exists locally, so it is reported as unverifiable there.

In CI (k3d on a GitHub-hosted runner, which runs on Azure), the cloud metadata endpoint **does** exist. The control pod reaches `169.254.169.254`, and the app pod is blocked, so every PR proves the metadata block against a real cloud metadata service. The same run had 178 requests and 0 failures during the rollout.

## Consequences

- ✅ Manifests are tested the same way locally and in CI before reaching any cloud.
- ⚠️ Local and production databases differ in implementation (StatefulSet vs CloudNativePG). Backups, failover and operator upgrades are exercised only in M5b.
- ⚠️ NetworkPolicy enforcement depends on the CNI. k3s ships an enforcing controller; on a CNI without one, the policies would be silently ignored, which the control-group test would detect.
- ⚠️ Ingress, TLS and the `prod` overlay come with the cloud cluster in M5b.
