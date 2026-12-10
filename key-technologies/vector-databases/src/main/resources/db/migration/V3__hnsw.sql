-- Episode 2. points_flat: the same rows with no vector index, so the only way to find neighbours is to compare the
-- query with all 100,000 (exact). points gets an HNSW graph over cosine distance.
--
-- m = 16 links per node is pgvector's default; ef_construction is doubled from its default of 64. On this
-- clustered data the default graph left about 1 query in 20 stranded in the wrong cluster (recall@10 0.93, some
-- queries 0); a wider candidate list while building links the clusters better (0.98-0.99, about 1 query in 100 still
-- stranded at the default ef_search), at the same index size. Measured in this repo; see the README. Measure on your
-- own data: that is what an evaluation set is for.
CREATE TABLE points_flat (LIKE points INCLUDING ALL);
INSERT INTO points_flat SELECT * FROM points;
ANALYZE points_flat;

CREATE INDEX points_embedding_hnsw ON points USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 128);
