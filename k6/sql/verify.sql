-- Post-run correctness check: oversold_seats must be 0, and
-- sold_seats = sold_allocations = k6 sales_confirmed.
SELECT
    (SELECT count(*) FROM inv_seats WHERE status = 'SOLD')                AS sold_seats,
    (SELECT count(*) FROM inv_seat_allocations WHERE status = 'SOLD')     AS sold_allocations,
    (SELECT count(*) FROM (
                              SELECT event_id, seat_id FROM inv_seat_allocations
                              WHERE status = 'SOLD' GROUP BY event_id, seat_id HAVING count(*) > 1
                          ) d)                                            AS oversold_seats;
