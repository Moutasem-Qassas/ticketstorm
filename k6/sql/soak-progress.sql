-- Seeding progress for soak events: catalog events | events with inventory seats | inventory seats |
-- incomplete EventPublished publications. Ready when the 2nd = the 1st, the 3rd = 500 x the 1st and the 4th = 0.
SELECT (SELECT count(*) FROM cat_events WHERE name LIKE 'Soak Event %'),
       (SELECT count(DISTINCT s.event_id) FROM inv_seats s JOIN cat_events e ON e.id = s.event_id WHERE e.name LIKE 'Soak Event %'),
       (SELECT count(*) FROM inv_seats s JOIN cat_events e ON e.id = s.event_id WHERE e.name LIKE 'Soak Event %'),
       (SELECT count(*) FROM event_publication WHERE event_type LIKE '%EventPublished' AND completion_date IS NULL);
