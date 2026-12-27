# ADR-0009: Stateless HTTP Basic for a single administrator

- **Status:** Accepted
- **Date:** 2026-12-27
- **Supersedes:** the "Admin – GitHub OAuth" idea in the initial architecture

## Context

The API could create monitors without authentication, so Pulse could not be exposed. There is one administrator, two replicas without shared sessions, and scripts and Prometheus need access too.

## Decision

- **Deny by default.** Only the status page, its assets and the health probes are public. A new endpoint is private unless someone opens it.
- **HTTP Basic with one account from configuration**, without server-side sessions. Any replica can serve any request, rollouts log nobody out, and `curl`, browsers and Prometheus all use the same mechanism. GitHub OAuth would add a registered app, a callback URL per environment and a shared session store for a single user.
- **No default password.** Unset, a random one is generated and logged at each start. In Kubernetes the Secret is mandatory.
- **CSRF tokens for the admin forms, not for the API.** Browsers attach Basic credentials to cross-site requests too. The forms use a token in a `SameSite=Strict` cookie. The API only accepts JSON, `PUT` and `DELETE`, which another site can only send after a CORS preflight that Pulse never grants.

## Consequences

- ✅ `SecurityIT` checks the public/private split, the cross-site cases and the headers on error responses.
- ⚠️ Credentials travel with every request, so TLS is mandatory. The production ingress redirects HTTP to HTTPS.
- ⚠️ No logout and no login throttling. The generated 192-bit password makes guessing impractical.
- ℹ️ More than one user, or multi-tenancy, would need a new decision (OIDC).
