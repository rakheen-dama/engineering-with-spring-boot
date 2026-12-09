-- Episode 2: what each downstream service received.
CREATE TABLE received_scan (
    service  text NOT NULL,
    topic    text NOT NULL,
    event_id text NOT NULL
);
CREATE INDEX ON received_scan (service, topic);

-- Episode 3: every time a consumer applied a scan. No unique key on purpose: applying twice shows up.
CREATE TABLE applied_scan (
    id       bigserial PRIMARY KEY,
    topic    text NOT NULL,
    event_id text NOT NULL
);
CREATE INDEX ON applied_scan (topic);

-- Episode 3: the idempotent consumer's memory of what it has already applied.
CREATE TABLE processed_event (
    consumer text NOT NULL,
    event_id text NOT NULL,
    PRIMARY KEY (consumer, event_id)
);
