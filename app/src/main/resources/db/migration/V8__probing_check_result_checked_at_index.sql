-- Owner: probing module.
-- Supports time-range scans across all monitors (retention, p95 of the last 24 h). Results are
-- appended in time order, so a BRIN index is enough: a few pages instead of an entry per row, and
-- almost free to maintain on every probe.
--
-- CONCURRENTLY: the old version keeps inserting results while the new one migrates during a rollout,
-- and a plain CREATE INDEX would block those writes. It cannot run inside a transaction, so this file
-- must contain nothing else (Flyway then runs it without one).
CREATE INDEX CONCURRENTLY IF NOT EXISTS check_result_checked_at_brin
    ON check_result USING brin (checked_at) WITH (autosummarize = on);
