-- Owner: notifications module.
-- One row per (incident transition, channel). Makes delivery idempotent across event redelivery
-- and concurrent replicas, and carries retry state (attempts, backoff, lease).
CREATE TABLE notification_delivery
(
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    incident_id     UUID                     NOT NULL,
    transition      VARCHAR(16)              NOT NULL, -- OPENED | RESOLVED
    channel         VARCHAR(16)              NOT NULL, -- telegram | log
    status          VARCHAR(16)              NOT NULL, -- PENDING | SENDING | SENT | ABANDONED
    attempts        INT                      NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    lease_until     TIMESTAMP WITH TIME ZONE,
    last_error      VARCHAR(512),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at         TIMESTAMP WITH TIME ZONE,
    CONSTRAINT notification_delivery_unique UNIQUE (incident_id, transition, channel)
);
