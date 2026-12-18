-- Who there is. The people stand in for accounts (contracts/README.md, "Who is calling"); the gateway names one per request.
CREATE TABLE people (
    id   text PRIMARY KEY CHECK (id ~ '^[a-z]{2,20}$'),
    name text NOT NULL,
    role text NOT NULL CHECK (role IN ('maker', 'learner'))
);

CREATE TABLE benches (
    id    text PRIMARY KEY CHECK (id ~ '^[a-z0-9-]{1,40}$'),
    name  text NOT NULL,
    maker text NOT NULL UNIQUE REFERENCES people
);

INSERT INTO people (id, name, role) VALUES
    ('mara', 'Mara', 'maker'), ('tomas', 'Tomas', 'maker'), ('ines', 'Ines', 'learner'), ('wil', 'Wil', 'learner');
INSERT INTO benches (id, name, maker) VALUES
    ('kiln-lane', 'Kiln Lane Pottery', 'mara'), ('spoke-and-chain', 'Spoke & Chain', 'tomas');

-- One row per clip, from the moment its file is announced (contracts/README.md, "A clip's status"). Two statuses are never
-- shown: 'opening', while the row is there and storage's upload isn't yet, and 'discarded'.
--   version     one more with every change of status; decides which copy of the clip in Redis is the newer one
--   upload_id   storage's name for the upload. On a discarded clip: its parts are still in storage
--   request_key the Idempotency-Key it was announced with: the same request again is this clip, not another one
--   requests    how many requests named this upload
--   touched_at  the upload's last sign of life
--   changed_at  when the status last changed
--   published   what processing-service published: files, sound, qualities
--   processing  how it went, as the makers' page shows it
CREATE TABLE clips (
    id             uuid             PRIMARY KEY,
    maker          text             NOT NULL REFERENCES benches (maker),
    title          text             NOT NULL CHECK (length(title) BETWEEN 1 AND 100),
    summary        text             NOT NULL CHECK (length(summary) <= 200),
    status         text             NOT NULL CHECK (status IN ('opening', 'unfinished', 'finishing', 'uploaded', 'processing',
                                                               'ready', 'refused', 'discarded')),
    version        integer          NOT NULL DEFAULT 0,
    size_bytes     bigint           NOT NULL CHECK (size_bytes > 0),
    fingerprint    text             NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    upload_id      text,
    request_key    text,
    requests       integer          NOT NULL DEFAULT 1,
    created_at     timestamptz      NOT NULL DEFAULT now(),
    touched_at     timestamptz      NOT NULL DEFAULT now(),
    changed_at     timestamptz      NOT NULL DEFAULT now(),
    uploaded_at    timestamptz,
    ready_at       timestamptz,
    length_seconds double precision CHECK (length_seconds > 0),
    published      jsonb,
    refusal_reason text,
    refusal_text   text,
    processing     jsonb,
    UNIQUE (maker, request_key),
    CHECK (status <> 'ready' OR (uploaded_at, ready_at, length_seconds, published, processing) IS NOT NULL),
    CHECK (status <> 'refused' OR (refusal_reason, refusal_text, processing) IS NOT NULL),
    CHECK (status NOT IN ('uploaded', 'processing') OR uploaded_at IS NOT NULL)
);
CREATE INDEX clips_ready ON clips (maker, ready_at DESC, id DESC) WHERE status = 'ready';
CREATE INDEX clips_own ON clips (maker, created_at DESC, id DESC);
CREATE INDEX clips_open ON clips (status, changed_at) WHERE status NOT IN ('ready', 'refused');
CREATE INDEX clips_changed ON clips (changed_at);

-- Parts as they were reported, after a look into storage. Only to say how far it is: finishing asks storage itself.
CREATE TABLE upload_parts (
    clip_id uuid    NOT NULL REFERENCES clips ON DELETE CASCADE,
    part    integer NOT NULL CHECK (part >= 1),
    etag    text    NOT NULL,
    bytes   bigint  NOT NULL,
    PRIMARY KEY (clip_id, part)
);

-- A number for each time somebody opens a clip, larger than every one before it.
CREATE SEQUENCE viewings;

-- Where somebody stopped. At most 5 s behind Redis. (viewing, ordering) says which report is the later one.
CREATE TABLE positions (
    person      text             NOT NULL REFERENCES people,
    clip_id     uuid             NOT NULL REFERENCES clips ON DELETE CASCADE,
    viewing     bigint           NOT NULL,
    ordering    bigint           NOT NULL,
    position    double precision NOT NULL CHECK (position >= 0),
    reported_at timestamptz      NOT NULL,
    PRIMARY KEY (person, clip_id)
);
CREATE INDEX positions_recent ON positions (person, reported_at DESC);
CREATE INDEX positions_old ON positions (reported_at);
