-- Episode 7: user profiles, cached in Redis.
CREATE TABLE profiles (
    id           bigserial PRIMARY KEY,
    display_name text NOT NULL
);
