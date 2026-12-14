-- Owner: incidents module.
CREATE TABLE incident
(
    id             UUID PRIMARY KEY,
    monitor_id     UUID                     NOT NULL,
    monitor_name   VARCHAR(100)             NOT NULL,
    url            VARCHAR(2048)            NOT NULL,
    started_at     TIMESTAMP WITH TIME ZONE NOT NULL, -- first failure of the run
    opened_at      TIMESTAMP WITH TIME ZONE NOT NULL, -- when the failure threshold was reached
    resolved_at    TIMESTAMP WITH TIME ZONE,
    resolution     VARCHAR(16),
    failure_reason VARCHAR(32)              NOT NULL,
    failure_detail VARCHAR(512),
    CONSTRAINT incident_resolution_consistent CHECK ((resolved_at IS NULL) = (resolution IS NULL))
);

-- Invariant enforced by the database, not just by code: at most one open incident per monitor.
CREATE UNIQUE INDEX incident_one_open_per_monitor ON incident (monitor_id) WHERE resolved_at IS NULL;
CREATE INDEX incident_opened_at_idx ON incident (opened_at DESC);

-- Latest probe observation applied per monitor. Events can be redelivered or processed out of
-- order (at-least-once, async listeners); anything not newer than this is discarded.
CREATE TABLE incident_monitor_state
(
    monitor_id       UUID PRIMARY KEY,
    last_observed_at TIMESTAMP WITH TIME ZONE NOT NULL
);
