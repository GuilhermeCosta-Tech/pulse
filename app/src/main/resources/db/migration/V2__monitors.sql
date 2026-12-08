-- Owner: monitors module.
CREATE TABLE monitor
(
    id               UUID PRIMARY KEY,
    name             VARCHAR(100)             NOT NULL,
    url              VARCHAR(2048)            NOT NULL,
    method           VARCHAR(8)               NOT NULL,
    expected_status  INT                      NOT NULL CHECK (expected_status BETWEEN 100 AND 599),
    interval_seconds INT                      NOT NULL CHECK (interval_seconds BETWEEN 10 AND 86400),
    timeout_ms       INT                      NOT NULL CHECK (timeout_ms BETWEEN 100 AND 30000),
    enabled          BOOLEAN                  NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    version          BIGINT                   NOT NULL
);

CREATE INDEX monitor_name_idx ON monitor (name);
