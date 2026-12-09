-- Episode 2: one profile-page query, three copies of the same posts table. Only their indexes differ.
-- (Seeded by ProfileData: 200,000 rows each, 100 posts per user, spread across the table.)
CREATE TABLE profile_posts_no_index (
    id         bigint      PRIMARY KEY,
    user_id    bigint      NOT NULL,
    title      text        NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE TABLE profile_posts_composite (LIKE profile_posts_no_index INCLUDING ALL);
CREATE TABLE profile_posts_covering  (LIKE profile_posts_no_index INCLUDING ALL);

-- Key columns in the order the query uses them: equality first, then the sort.
CREATE INDEX profile_posts_composite_user_created ON profile_posts_composite (user_id, created_at DESC);

-- The same keys, plus the columns the query returns as payload: Postgres can answer from the index alone.
CREATE INDEX profile_posts_covering_user_created ON profile_posts_covering (user_id, created_at DESC)
    INCLUDE (id, title);

-- Episode 2b: members leave, and their email may sign up again. Only one ACTIVE member per email, so the
-- uniqueness (and the index) covers active rows only. (Seeded by ProfileData: 100,000 rows, 20% active.)
CREATE TABLE members (
    id     bigint PRIMARY KEY,
    email  text   NOT NULL,
    status text   NOT NULL CHECK (status IN ('active', 'deleted'))
);
CREATE UNIQUE INDEX members_active_email ON members (email) WHERE status = 'active';
