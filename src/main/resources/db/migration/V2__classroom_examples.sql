INSERT INTO users (id, name) VALUES
    (101, 'Amy'), (102, 'Ben'), (103, 'Chris'), (104, 'Dana'), (105, 'Evan');
ALTER TABLE users ALTER COLUMN id RESTART WITH 106;

-- Dates are relative to first installation and never shift on restart.
WITH schedule AS (
    SELECT date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' AS today
)
INSERT INTO events
    (id, title, description, location, capacity, confirmed_count, last_queue_seq,
     registration_deadline, starts_at, status)
SELECT id, title, description, location, capacity, confirmed_count, seq,
       today + start_offset - interval '2 hours', today + start_offset, status
FROM schedule CROSS JOIN (VALUES
    (41, 'Planning meeting', 'Hidden draft.', 'Union', 6, 0, 0, interval '2 days 18 hours', 'DRAFT'),
    (42, 'Board Game Club',
        'Pick a game, meet a new opponent and learn the rules together. All experience levels welcome.',
        'Student Union · Room 204', 2, 2, 2, interval '7 days 23 hours', 'PUBLISHED'),
    (43, 'Pottery Workshop',
        'Shape a small clay bowl by hand. Clay and tools are provided.',
        'Arts Centre · Studio 3', 8, 2, 0, interval '9 days 19 hours', 'PUBLISHED'),
    (44, 'Sunset Photo Walk',
        'Join a golden-hour walk across campus. Bring a phone or camera.',
        'North Gate', 12, 1, 0, interval '10 days 22 hours', 'PUBLISHED'),
    (45, 'Campus Run Club',
        'Meet for an easy 5 km loop. We run at a conversational pace.',
        'Athletics Track', 15, 2, 0, interval '12 days 13 hours', 'PUBLISHED'),
    (46, 'Open Mic Night',
        'Share a song, a poem or a story in a five-minute set.',
        'Union Café', 4, 4, 0, interval '15 days 00 hours', 'PUBLISHED'),
    (47, 'Coffee & Code',
        'Pair up to build a small web project. Bring a laptop.',
        'Library · Lab 2', 10, 0, 0, interval '16 days 17 hours', 'PUBLISHED')
) AS data(id, title, description, location, capacity, confirmed_count, seq, start_offset, status);
ALTER TABLE events ALTER COLUMN id RESTART WITH 48;

INSERT INTO registrations (event_id, user_id, status, queue_seq) VALUES
    (42, 101, 'CONFIRMED', NULL), (42, 102, 'CONFIRMED', NULL),
    (42, 103, 'WAITLISTED', 1), (42, 104, 'WAITLISTED', 2),
    (43, 103, 'CONFIRMED', NULL), (43, 105, 'CONFIRMED', NULL),
    (44, 102, 'CONFIRMED', NULL),
    (45, 104, 'CONFIRMED', NULL), (45, 105, 'CONFIRMED', NULL),
    (46, 102, 'CONFIRMED', NULL), (46, 103, 'CONFIRMED', NULL),
    (46, 104, 'CONFIRMED', NULL), (46, 105, 'CONFIRMED', NULL);
