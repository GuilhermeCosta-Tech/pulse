# ADR-0007: Container image with Jib, distroless base and a signed supply chain

- **Status:** Accepted
- **Date:** 2026-12-14

## Context

M5 deploys Pulse to k3s on an Oracle Cloud **ARM** VM, while developers and CI runners are often amd64. The image should be small, contain only what the app needs, run without privileges, and be traceable from a running pod back to the exact commit and dependencies.

## Decisions

- **Jib instead of a Dockerfile.** Jib builds the OCI image straight from Maven, with no Docker daemon. It layers dependencies separately from classes, so code-only changes push a few KB. Jib never executes commands inside the image, so **multi-arch (arm64 + amd64) builds need neither an ARM runner nor QEMU emulation**. This replaces the plan's "build on an `ubuntu-24.04-arm` runner".
- **Distroless Java 21 base (Debian 13), pinned by digest.** The base has a JRE and nothing else: no shell and no package manager, which shrinks the attack surface and the CVE noise. Pinning by digest makes builds reproducible and immune to tag changes. The digest is refreshed manually (monthly) because Dependabot cannot track it inside `pom.xml`.
- **Runtime hardening.** The image runs as the distroless `nonroot` user (65532). The JVM sizes its heap from the container limit (`MaxRAMPercentage=75`) and exits on OOM, so the orchestrator restarts a clean process. Shutdown is graceful (`server.shutdown=graceful`, 20 s per phase) and stays inside Kubernetes' default 30 s grace period.
- **Prove it runs before publishing.** On every PR, CI builds the real image and runs `scripts/smoke-test.sh` against it. The test uses a read-only root filesystem, `--cap-drop ALL`, `no-new-privileges` and a 512 MiB limit; it checks readiness, the API and the page, and that SIGTERM shuts down gracefully in under 25 s. Trivy fails the build on fixable HIGH/CRITICAL vulnerabilities.
- **Signed, attested, traceable.** Only on `main`:
  - CI publishes `ghcr.io/guilhermecosta-tech/pulse` with an immutable `sha-<commit>` tag and a moving `main` tag (no `latest`).
  - The image is signed with **cosign keyless**: the signature binds the image digest to this repository's workflow identity through GitHub OIDC, with no long-lived keys.
  - A CycloneDX SBOM is attached as an attestation.
  - OCI labels record the source repository and revision.
- **Pinned CI dependencies.** Third-party actions are pinned to commit SHAs, and tool images (Trivy, gitleaks) to digests. Trivy runs from its image, not from its GitHub Action, whose release tags were once hijacked.

## The scan paid off on its first run

The first CI run used `java21-debian12`. The smoke test passed, but Trivy failed the build: the Debian 12 distroless image carried outdated `libexpat`, `zlib`, `liblcms2` and `libuuid`, all with fixed versions available. Debian 12 distroless images had stopped receiving rebuilds. Switching to `java21-debian13` fixed it, and the vulnerable base never reached the registry.

## Consequences

- ✅ One `mvn` command produces the same image on any machine, for both architectures.
- ✅ M5 can deploy by immutable tag or digest and verify the signature at admission (`cosign verify --certificate-identity-regexp … --certificate-oidc-issuer https://token.actions.githubusercontent.com`).
- ⚠️ No shell in the image: debugging uses `kubectl debug` with an ephemeral container.
- ⚠️ The published multi-arch image is rebuilt in the `publish` job, not copied from the tested amd64 tarball. Builds are reproducible from the same commit and lockstep dependencies, so the risk is accepted to keep the pipeline simple.
- ⚠️ The GHCR package inherits the repository's private visibility. The cluster will need a pull secret, unless the repository goes public before M5.
- ℹ️ On networks with TLS interception, the JVM may reject `gcr.io`. For local smoke tests, override the base with `-Dimage.base=eclipse-temurin:21-jre` (Docker Hub). CI always uses the distroless base.
