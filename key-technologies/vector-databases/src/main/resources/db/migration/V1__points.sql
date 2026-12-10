-- The synthetic set the index episodes run on: 100,000 unit vectors of 384 dimensions (the size of
-- all-MiniLM-L6-v2's), in 100 clusters. Real embeddings are not spread evenly over all 384 directions: a
-- topic varies along a few. So each point is its cluster's centre, plus a random mix of 16 directions that belong to
-- that cluster, plus a little noise in every direction. Seeded, so every database gets the same vectors.
--
-- Embedding 100,000 texts with a real model takes minutes on a laptop CPU; generating these takes ~20 s.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE point_centres (cluster int PRIMARY KEY, centre vector(384) NOT NULL);
CREATE TABLE point_directions (cluster int NOT NULL, n int NOT NULL, direction vector(384) NOT NULL,
                               PRIMARY KEY (cluster, n));

SELECT setseed(0.42);
-- `+ 0 * cluster` ties each random draw to the outer row; without it Postgres evaluates the array once.
INSERT INTO point_centres
SELECT cluster, l2_normalize(array(SELECT random_normal() + 0 * cluster FROM generate_series(1, 384))::vector)
FROM generate_series(0, 99) cluster;
INSERT INTO point_directions
SELECT cluster, n, l2_normalize(array(SELECT random_normal() + 0 * cluster + 0 * n FROM generate_series(1, 384))::vector)
FROM generate_series(0, 99) cluster, generate_series(1, 16) n;

-- One new point of a cluster. random_normal() makes it different on every call.
CREATE FUNCTION point_in(c int) RETURNS vector LANGUAGE plpgsql VOLATILE AS $$
BEGIN
    RETURN l2_normalize(
        (SELECT centre FROM point_centres WHERE cluster = c)
        + (SELECT sum(direction * array_fill(random_normal(0, 0.25)::real, array[384])::vector)
           FROM point_directions WHERE cluster = c)
        + array(SELECT random_normal(0, 0.01) FROM generate_series(1, 384))::vector);
END
$$;

-- seller = id % 1000, so each seller's points all sit in one cluster (seller 17 in cluster 17): what a seller
-- sells is one kind of thing.
CREATE TABLE points (
    id        bigint PRIMARY KEY,
    cluster   int NOT NULL,
    seller    int NOT NULL,
    embedding vector(384) NOT NULL
);

SELECT setseed(0.43);
INSERT INTO points SELECT i, i % 100, i % 1000, point_in((i % 100)::int) FROM generate_series(1, 100000) i;

-- 100 query vectors: new points, not in the table, one per cluster. A query is "find what is similar to this new
-- thing".
CREATE TABLE point_queries (qid int PRIMARY KEY, cluster int NOT NULL, q vector(384) NOT NULL);
SELECT setseed(0.44);
INSERT INTO point_queries SELECT qid, (qid * 37) % 100, point_in(((qid * 37) % 100)::int) FROM generate_series(1, 100) qid;

ANALYZE points;   -- Flyway runs each migration in a transaction, where VACUUM is not allowed
