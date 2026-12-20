-- Cumulative database counters; run-series-cloud.sh saves them before and after every run.
SELECT xact_commit, xact_rollback, deadlocks, tup_updated, tup_inserted, blks_hit, blks_read
FROM pg_stat_database
WHERE datname = current_database();
