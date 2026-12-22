-- Which topic a partition's position in Kafka belongs to, by the topic's id. One that was deleted and made again has another
-- id, and the old position says nothing about it (contracts/events.md).
CREATE TABLE read_topics (
    topic     text NOT NULL,
    partition int  NOT NULL,
    topic_id  text NOT NULL,
    PRIMARY KEY (topic, partition)
);
