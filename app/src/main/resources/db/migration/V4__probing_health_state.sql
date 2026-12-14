-- Owner: probing module.
-- Health state per target, so probing can publish ProbeFailed for each failure and
-- ProbeRecovered only on the DOWN -> UP transition (healthy probes publish nothing).
ALTER TABLE probe_target
    ADD COLUMN name                 VARCHAR(100)             NOT NULL DEFAULT '',
    ADD COLUMN consecutive_failures INT                      NOT NULL DEFAULT 0,
    ADD COLUMN failing_since        TIMESTAMP WITH TIME ZONE,
    ADD COLUMN last_checked_at      TIMESTAMP WITH TIME ZONE;
