# ADR-0001: Modular monolith instead of microservices

- **Status:** Accepted
- **Date:** 2026-12-07

## Context

Pulse has five cohesive capabilities (monitors, probing, incidents, notifications, status page). It runs on a single small node and is developed by one person. Microservices would add network hops, distributed transactions, per-service pipelines and operational overhead without a scaling or team-autonomy need to justify them.

## Decision

Build a single Spring Boot deployable organized as a **modular monolith** with Spring Modulith:

- one top-level package per module, internals kept package-private;
- cross-module communication via domain events persisted in the event publication registry;
- boundaries enforced by `ApplicationModules.verify()` in the test suite.

## Consequences

- ✅ One build, one deploy, one database; local transactions keep consistency simple.
- ✅ Module boundaries are explicit and tested, so a module can be extracted later if a measured need appears (e.g., probing needs independent scaling).
- ⚠️ All modules share a runtime: a memory leak in one affects all. Mitigated with resource limits, health probes and 2 replicas.
- ⚠️ Discipline is required to avoid sharing tables across modules; enforced by review and the verification test.
