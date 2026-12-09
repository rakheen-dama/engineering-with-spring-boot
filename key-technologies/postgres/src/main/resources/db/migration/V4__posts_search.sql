-- Episodes 3-5: one posts table, three kinds of search, three kinds of index.
-- (Seeded by PostsData: 100,000 generated posts, plus a few planted ones the contracts look for.)
CREATE TABLE posts (
    id       bigint PRIMARY KEY,
    user_id  bigint NOT NULL,
    content  text   NOT NULL,
    -- Episode 3: the post's words, stemmed ("running" -> "run"). Generated columns are VIRTUAL by default
    -- since Postgres 18, and a virtual column cannot be indexed, so this one is STORED.
    search   tsvector GENERATED ALWAYS AS (to_tsvector('english', content)) STORED,
    -- Episode 4: attributes that vary by post: {"type": "video", "hashtags": ["coding"]}.
    metadata jsonb  NOT NULL DEFAULT '{}',
    -- Episode 5: where it was posted. Plain coordinates, and the same point as a PostGIS geography.
    lat      double precision NOT NULL,
    lon      double precision NOT NULL,
    location geography(Point, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(lon, lat), 4326)::geography) STORED
);

-- An inverted index: each lexeme -> the posts that contain it.
CREATE INDEX posts_search_idx ON posts USING gin (search);
-- An inverted index over every key and value in the document; serves @> (containment), not ->>.
CREATE INDEX posts_metadata_idx ON posts USING gin (metadata);
-- An R-tree-like index of bounding boxes; serves ST_DWithin.
CREATE INDEX posts_location_idx ON posts USING gist (location);
