-- Episode 7: notifications the mail gateway accepted. One per scan, however often it is retried.
CREATE TABLE notification (
    topic    text NOT NULL,
    event_id text NOT NULL,
    PRIMARY KEY (topic, event_id)
);
