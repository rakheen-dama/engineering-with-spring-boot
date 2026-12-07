-- Episode 4: the batch consumer keeps its Kafka positions here, next to the counts, and moves
-- both in one transaction. A replayed batch is then recognised and skipped: exactly-once into
-- Postgres, on top of at-least-once delivery from Kafka.
CREATE TABLE consumer_offsets (
    topic       TEXT    NOT NULL,
    partition   INT     NOT NULL,
    next_offset BIGINT  NOT NULL,
    PRIMARY KEY (topic, partition)
);
