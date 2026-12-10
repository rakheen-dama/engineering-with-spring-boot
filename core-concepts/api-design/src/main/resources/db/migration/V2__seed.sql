-- 100 venues; venue 1 is manager-a's and venue 2 manager-b's (episode 8).
INSERT INTO venues (name, city, address, manager)
SELECT 'Venue ' || n,
       (ARRAY['Johannesburg', 'Cape Town', 'Durban', 'Pretoria'])[1 + n % 4],
       n || ' Main Road',
       CASE n WHEN 1 THEN 'manager-a' WHEN 2 THEN 'manager-b' END
FROM generate_series(1, 100) AS n;

-- One event per venue, the newest last.
INSERT INTO events (venue_id, name, description, starts_at, created_at)
SELECT n, 'Event ' || n,
       repeat('A night to remember. ', 25),
       timestamptz '2027-03-01 19:00+02' + n * interval '1 day',
       timestamptz '2026-12-01 00:00+00' + n * interval '1 minute'
FROM generate_series(1, 100) AS n;

-- Events 1-10 have 2,000 seats each: 200 VIP, 1,500 GA, 300 Balcony.
INSERT INTO tickets (event_id, section, seat, price)
SELECT e, s.section, s.section || '-' || n, s.price
FROM generate_series(1, 10) AS e,
     (VALUES ('VIP', 200, 120.00), ('GA', 1500, 45.00), ('Balcony', 300, 65.00)) AS s(section, seats, price),
     generate_series(1, s.seats) AS n;

-- Test keys (values in plain text here only because this is a teaching repo; never ship keys in migrations).
--   partner-test-key-1   : a reporting partner, may read sales reports (episode 8)
--   inventory-test-key-1 : the booking side calling the inventory service (episode 4)
INSERT INTO api_keys (name, key_hash, role) VALUES
    ('reporting-partner', encode(sha256('partner-test-key-1'::bytea), 'hex'), 'partner'),
    ('booking-service',   encode(sha256('inventory-test-key-1'::bytea), 'hex'), 'service');
