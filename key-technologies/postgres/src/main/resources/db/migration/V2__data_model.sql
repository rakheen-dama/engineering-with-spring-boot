-- Episode 1: the social network's core tables. Foreign keys make Postgres refuse a row that points
-- at nothing: a participant who is not a user, a message in a thread that does not exist.
CREATE TABLE users (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username   text        NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE dm_threads (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE dm_participants (
    thread_id bigint NOT NULL REFERENCES dm_threads (id),
    user_id   bigint NOT NULL REFERENCES users (id),
    PRIMARY KEY (thread_id, user_id)
);

CREATE TABLE dm_messages (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    thread_id bigint NOT NULL REFERENCES dm_threads (id),
    sender_id bigint NOT NULL REFERENCES users (id),
    body      text   NOT NULL,
    sent_at   timestamptz NOT NULL DEFAULT now(),
    -- The sender must be in the thread: a composite foreign key onto the participants.
    FOREIGN KEY (thread_id, sender_id) REFERENCES dm_participants (thread_id, user_id)
);

INSERT INTO users (username) SELECT 'user' || n FROM generate_series(1, 2000) AS n;
