-- Offsets only mean something for the topic they were read from. A topic that is deleted and
-- created again keeps its name but gets a new topic id, and starts again at offset 0. Rows
-- written before this migration get the current id when their partitions are next assigned.
ALTER TABLE consumer_offsets ADD COLUMN topic_id TEXT;
