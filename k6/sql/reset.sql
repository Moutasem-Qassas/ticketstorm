-- Local benchmarking : resets EVERY seat and deletes EVERY allocation.
DELETE FROM inv_seat_allocations;
UPDATE inv_seats SET status = 'AVAILABLE', version = version + 1, updated_at = now();
