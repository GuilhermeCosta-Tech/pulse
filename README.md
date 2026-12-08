# Pulse

> Uptime and API health monitoring with a public status page — built as a lean, production-grade Java system that runs on a **$0/month** Kubernetes cluster.

Pulse probes HTTP endpoints on a schedule, tracks uptime, p95 latency and SLO error budgets, opens incidents after consecutive failures (with flap protection), and alerts via Telegram/Discord.

**Status:** 🚧 early development — see [Roadmap](#roadmap).

## Why this project

This is a portfolio project focused on *engineering decisions*, not feature count:

- **Modular monolith** with enforced module boundaries (Spring Modulith) instead of premature microservices.
- **Reliable side effects** through a transactional outbox, retries with backoff, and idempotency keys.
- **Concurrency** with Java 21 virtual threads and distributed scheduling that is safe across replicas.
- **Real infrastructure at zero cost**: k3s on Oracle Cloud Always Free, GitOps with ArgoCD, Terraform, TLS, and observability.

Each significant choice is recorded as an [Architecture Decision Record](docs/adr/).

## Architecture

```mermaid
flowchart LR
  subgraph Internet
    U[User] -->|HTTPS| DNS[DuckDNS + Let's Encrypt]
    TG[Telegram / Discord]
    EXT[Monitored endpoints]
  end
  subgraph OCI["Oracle Cloud Always Free — ARM VM 4 OCPU / 24 GB"]
    subgraph K3S["k3s"]
      TR[Traefik Ingress + cert-manager] --> APP
      subgraph APP["pulse (Spring Boot / Java 21) x2 replicas"]
        M1[monitors] -->|MonitorChanged| M2[probing]
        M2 -->|ProbeFailed / ProbeRecovered| M3[incidents]
        M3 -->|IncidentOpened / Resolved| M4[notifications]
        M5[statuspage + API]
      end
      APP --> PG[(Postgres via CloudNativePG)]
      ARGO[ArgoCD] -.sync.-> APP
      ALLOY[Grafana Alloy] -.OTLP.-> GC
    end
    OS[(Object Storage — backups + Terraform state)]
    PG -.backup.-> OS
  end
  M2 -->|probes on virtual threads| EXT
  M4 --> TG
  GH[GitHub Actions → GHCR arm64] -.image.-> ARGO
  GC[Grafana Cloud Free]
```

More detail in [docs/architecture.md](docs/architecture.md).

## Tech stack

| Layer | Choice |
|---|---|
| Language / framework | Java 21, Spring Boot 4, Spring Modulith |
| Persistence | PostgreSQL, Flyway |
| Testing | JUnit 5, Testcontainers, WireMock, ArchUnit |
| Delivery | GitHub Actions, Jib (arm64), GHCR, ArgoCD |
| Infrastructure | Terraform (OCI), k3s, Traefik, cert-manager, CloudNativePG, Sealed Secrets |
| Observability | Micrometer, OpenTelemetry, Grafana Alloy, Grafana Cloud |

## Roadmap

- [ ] **M0** – Repository, guardrails, architecture docs
- [ ] **M1** – Monitors CRUD + scheduled probing
- [ ] **M2** – Incidents + notifications (outbox, retries, idempotency)
- [ ] **M3** – Public status page (uptime, p95, error budget)
- [ ] **M4** – Container image + CI
- [ ] **M5** – Kubernetes (k3d locally, then OCI via Terraform + ArgoCD)
- [ ] **M6** – Observability + polish
- [ ] **M7** – Load testing, tested failure modes, zero-downtime migrations, multi-tenancy, self-SLOs

## License

[MIT](LICENSE)
