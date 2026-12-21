-- Exports the soak events and their seats as data/events.json for capacity.js and soak.js:
-- [{ "eventId": "...", "seats": ["...", ...] }, ...], in sale order (by name: Soak Event 0001, 0002, ...).
-- Run only after every soak event has its inventory seats (the seats are created asynchronously):
--   SELECT count(DISTINCT s.event_id) FROM inv_seats s JOIN cat_events e ON e.id = s.event_id WHERE e.name LIKE 'Soak Event %';
SELECT json_agg(json_build_object('eventId', e.id, 'seats', seats.ids) ORDER BY e.name)
FROM cat_events e
JOIN LATERAL (SELECT json_agg(s.seat_id ORDER BY s.seat_id) AS ids FROM inv_seats s WHERE s.event_id = e.id) seats ON true
WHERE e.name LIKE 'Soak Event %';
