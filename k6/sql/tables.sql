-- Size and dead rows of the tables a long run writes to; run-steady-cloud.sh samples it every minute.
-- Steady growth of size_bytes is expected for allocations and event_publication (one row per sale);
-- dead rows that keep climbing mean autovacuum is falling behind.
SELECT to_char(clock_timestamp(), 'HH24:MI:SS') AS time, relname, n_live_tup, n_dead_tup,
       pg_total_relation_size(relid) AS size_bytes,
       to_char(last_autovacuum, 'HH24:MI:SS') AS last_autovacuum
FROM pg_stat_user_tables
WHERE relname IN ('inv_seats', 'inv_seat_allocations', 'event_publication')
ORDER BY relname;
