-- Episode 9: a profile the user edits, then looks at.
CREATE TABLE profiles (
    user_id bigint PRIMARY KEY REFERENCES users (id),
    bio     text   NOT NULL
);

-- Episode 9b: acknowledged payments must survive losing the primary.
CREATE TABLE payments (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    amount_cents bigint NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);
