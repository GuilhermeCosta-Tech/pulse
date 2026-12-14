-- Owner: probing module.
-- Hourly counters per monitor, updated in the same transaction as each probe result.
-- Long-window availability (30 days, daily bars, error budget) reads a few hundred rows per monitor
-- instead of tens of thousands of raw results, and survives raw-result retention.
CREATE TABLE check_rollup_hourly
(
    monitor_id     UUID                     NOT NULL,
    hour           TIMESTAMP WITH TIME ZONE NOT NULL, -- start of the UTC hour
    checks         INT                      NOT NULL,
    up_checks      INT                      NOT NULL,
    latency_sum_ms BIGINT                   NOT NULL,
    PRIMARY KEY (monitor_id, hour)
);

CREATE INDEX check_rollup_hourly_hour_idx ON check_rollup_hourly (hour);

-- Backfill from results recorded before this migration.
INSERT INTO check_rollup_hourly (monitor_id, hour, checks, up_checks, latency_sum_ms)
SELECT monitor_id,
       date_trunc('hour', checked_at, 'UTC'),
       count(*),
       count(*) FILTER (WHERE outcome = 'UP'),
       sum(latency_ms)
FROM check_result
GROUP BY monitor_id, date_trunc('hour', checked_at, 'UTC');
