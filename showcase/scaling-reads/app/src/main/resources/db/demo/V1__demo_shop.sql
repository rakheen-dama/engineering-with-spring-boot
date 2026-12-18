-- Demo data, only with DEMO_DATA=true (history table flyway_demo_history): 2,000 products and 60,000 reviews, 20,000 of
-- them on the trowel (product 1 of a new shop). Everything is computed, so every machine gets the same shop. Products are
-- found by SKU, not by number: the shop may have had some before.

INSERT INTO products (sku, name, description, price, category_id)
VALUES ('TW-TROWEL', 'The Thistlewick trowel',
        'Forged in one piece from carbon steel, with an ash handle that gets better with the years. The one thing people come back for.',
        18.50, 1);

WITH kinds (category_id, nouns, prefix) AS (VALUES
    (1, ARRAY['hand fork', 'trowel', 'secateurs', 'hoe', 'rake', 'dibber', 'weeding knife', 'spade'], 'HT'),
    (2, ARRAY['watering can', 'hose', 'sprinkler', 'mister', 'drip line', 'water butt', 'spray gun', 'hose reel'], 'WA'),
    (3, ARRAY['tomato seeds', 'sweet pea seeds', 'runner bean seeds', 'lettuce seeds', 'poppy seeds', 'courgette seeds', 'basil seeds', 'kale seeds'], 'SE'),
    (4, ARRAY['terracotta pot', 'window box', 'hanging basket', 'planter', 'saucer', 'seed tray', 'trough', 'cane basket'], 'PO'),
    (5, ARRAY['potting mix', 'leaf mould', 'bone meal', 'seaweed feed', 'bark chips', 'grit', 'compost', 'tomato feed'], 'SF'),
    (6, ARRAY['gloves', 'apron', 'sun hat', 'kneeling pad', 'wellies', 'sleeves', 'waxed jacket', 'socks'], 'CL')),
named AS (
    SELECT n, k.category_id, k.prefix,
           (ARRAY['Everyday', 'Orchard', 'Allotment', 'Cottage', 'Greenhouse', 'Balcony', 'Heritage', 'Little', 'Sturdy',
                  'Meadow', 'Kitchen garden', 'Border', 'Old English', 'Weekend', 'Walled garden'])[1 + (n / 6) % 15] AS style,
           k.nouns[1 + (n / 90) % 8] AS noun
    FROM generate_series(2, 2000) n JOIN kinds k ON k.category_id = 1 + n % 6)
INSERT INTO products (sku, name, description, price, category_id)
SELECT format('%s-%s', prefix, lpad(n::text, 4, '0')),
       format('%s %s no. %s', style, noun, 1 + n / 720),
       format('%s %s from the Thistlewick range: made to be used, easy to mend, and tried in our own garden for two seasons before it went on the shelf.', style, noun),
       (3 + (n * 7919) % 9000 / 100.0)::numeric(7, 2), category_id
FROM named ORDER BY n;

-- The trowel's 20,000, then 20 each for the others and one more for the first 20 of them: 60,000.
WITH demo AS (
    SELECT id AS product_id, CASE WHEN sku = 'TW-TROWEL' THEN 1 ELSE substr(sku, 4)::int END AS p
    FROM products WHERE sku = 'TW-TROWEL' OR sku ~ '^(HT|WA|SE|PO|SF|CL)-[0-9]{4}$'),
wanted AS (
    SELECT product_id, p, r FROM demo CROSS JOIN LATERAL generate_series(1, CASE WHEN p = 1 THEN 20000 WHEN p <= 21 THEN 21 ELSE 20 END) r),
written AS (
    SELECT product_id, p, r, hashint8(p::bigint * 100003 + r) AS h,
           now() - interval '1 year' + (interval '364 days') * r / (CASE WHEN p = 1 THEN 20000 ELSE 21 END) AS at
    FROM wanted)
INSERT INTO reviews (product_id, shopper, rating, comment, created_at)
SELECT product_id, 'gardener-' || lpad(r::text, 5, '0'),
       (ARRAY[5, 5, 5, 4, 5, 4, 4, 3, 5, 2, 4, 1])[1 + abs(h % (CASE WHEN p = 1 THEN 9 ELSE 12 END))],
       (ARRAY['Does what it says, season after season.', 'Bought a second one for my sister.', 'Lighter than I expected, in a good way.',
              'Survived a winter outside.', 'Arrived well packed. No complaints.', 'Good, though I would have liked it in green.',
              'My neighbour keeps borrowing it.', 'Solid. You can tell somebody thought about it.'])[1 + abs(h / 16 % 8)],
       at
FROM written ORDER BY at, product_id;

INSERT INTO product_summaries (product_id, category_id, name, price, category_name, rating_sum, review_count)
SELECT p.id, p.category_id, p.name, p.price, c.name, coalesce(r.total, 0), coalesce(r.n, 0)
FROM products p JOIN categories c ON c.id = p.category_id
LEFT JOIN (SELECT product_id, sum(rating) AS total, count(*) AS n FROM reviews GROUP BY product_id) r ON r.product_id = p.id
WHERE NOT EXISTS (SELECT 1 FROM product_summaries s WHERE s.product_id = p.id);

ANALYZE products;
ANALYZE reviews;
ANALYZE product_summaries;
