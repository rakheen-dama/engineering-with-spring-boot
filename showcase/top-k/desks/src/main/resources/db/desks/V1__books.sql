-- The libraries' own books: what each desk lent, and what Dueslip said it has. Nothing here comes from Dueslip but the 202s.

CREATE TABLE desks (
    desk_id   text PRIMARY KEY,
    lent      bigint NOT NULL DEFAULT 0,       -- ever
    handed_in bigint NOT NULL DEFAULT 0,       -- of those: with a 202
    CHECK (handed_in BETWEEN 0 AND lent)
);

INSERT INTO desks (desk_id)
SELECT 'desk-' || lpad(n::text, 2, '0') FROM generate_series(1, 40) n UNION ALL SELECT 'van-1';

-- Lent and not sealed yet, because the desk has a request waiting. A row is what one desk lent in one second.
CREATE TABLE collected (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    desk_id   text NOT NULL REFERENCES desks,
    title_ids text[] NOT NULL,
    loaned_at timestamptz[] NOT NULL,
    CHECK (cardinality(title_ids) = cardinality(loaned_at))
);

-- A sealed request. Its key and its loans never change: it is sent like this until it has its 202.
CREATE TABLE requests (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    desk_id     text NOT NULL REFERENCES desks,
    request_key uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    title_ids   text[] NOT NULL,
    loaned_at   timestamptz[] NOT NULL,
    loans       integer NOT NULL GENERATED ALWAYS AS (cardinality(title_ids)) STORED,
    is_first    boolean NOT NULL DEFAULT false,      -- one of the first loans: sent whatever is switched
    sent        boolean NOT NULL DEFAULT false,      -- may have been sent, so Dueslip may have counted it
    state       text NOT NULL DEFAULT 'waiting' CHECK (state IN ('waiting', 'handed-in', 'refused')),
    accepted_at timestamptz,                         -- by Dueslip's clock, from the 202
    CHECK (loans BETWEEN 1 AND 500 AND loans = cardinality(loaned_at)),
    CHECK ((state = 'handed-in') = (accepted_at IS NOT NULL))
);

CREATE INDEX requests_open ON requests (desk_id, id) WHERE state <> 'handed-in';

-- One row once the first loans are in the books.
CREATE TABLE first_loans (
    once       boolean PRIMARY KEY DEFAULT true CHECK (once),
    written_at timestamptz NOT NULL DEFAULT now()
);
