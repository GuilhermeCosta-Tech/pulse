-- Owner: probing module.

-- Local read model of monitors, maintained from MonitorUpserted / MonitorDeleted events.
-- `version` mirrors the monitor aggregate version so stale or reordered events are ignored.
-- Deleted monitors are kept as tombstones (deleted = true) for the same reason.
CREATE TABLE probe_target
(
    monitor_id       UUID PRIMARY KEY,
    url              VARCHAR(2048)            NOT NULL,
    method           VARCHAR(8)               NOT NULL,
    expected_status  INT                      NOT NULL,
    interval_seconds INT                      NOT NULL,
    timeout_ms       INT                      NOT NULL,
    enabled          BOOLEAN                  NOT NULL,
    deleted          BOOLEAN                  NOT NULL DEFAULT FALSE,
    version          BIGINT                   NOT NULL,
    next_probe_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Supports the "claim due targets" query (FOR UPDATE SKIP LOCKED) without scanning disabled rows.
CREATE INDEX probe_target_due_idx ON probe_target (next_probe_at) WHERE enabled AND NOT deleted;

CREATE TABLE check_result
(
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    monitor_id     UUID                     NOT NULL,
    checked_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    outcome        VARCHAR(8)               NOT NULL,
    failure_reason VARCHAR(32),
    status_code    INT,
    latency_ms     INT                      NOT NULL,
    error_detail   VARCHAR(512)
);

CREATE INDEX check_result_monitor_checked_at_idx ON check_result (monitor_id, checked_at DESC);
