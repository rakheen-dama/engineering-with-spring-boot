-- Cassandra has no Flyway: CassandraSchema runs this at startup. Every statement is IF NOT EXISTS (or idempotent).

-- Traces are read back by the tests and the endpoints. Cassandra keeps them with replication factor 2; three
-- copies let a trace be read at QUORUM while any one node is paused (episodes 3-5).
ALTER KEYSPACE system_traces WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 3};

-- The chat app's keyspace: three copies of every partition, one on each node.
CREATE KEYSPACE IF NOT EXISTS chat WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 3};

-- Episode 1, timestamp-key: a channel's messages clustered by the time they were sent, newest first.
CREATE TABLE IF NOT EXISTS chat.messages_by_time (
    channel_id bigint,
    sent_at    timestamp,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), sent_at)
) WITH CLUSTERING ORDER BY (sent_at DESC);

-- Episode 1, timeuuid-key: the same, clustered by a time-based UUID: it sorts by time and never repeats.
CREATE TABLE IF NOT EXISTS chat.messages (
    channel_id bigint,
    message_id timeuuid,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);

-- Episode 2: "a user's latest messages, across every channel". Each strategy has its own channel table, so an
-- index on one doesn't help another.
-- allow-filtering: the channel table only. Asking by author means filtering every partition on every node.
CREATE TABLE IF NOT EXISTS chat.posts_unindexed (
    channel_id bigint,
    message_id timeuuid,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);

-- sai: the same table with a Storage-Attached Index on author_id. USING 'sai' is needed: in 5.0 a plain
-- CREATE INDEX still makes a legacy secondary index (default_secondary_index: legacy_local_table).
CREATE TABLE IF NOT EXISTS chat.posts_indexed (
    channel_id bigint,
    message_id timeuuid,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);
CREATE INDEX IF NOT EXISTS posts_indexed_author ON chat.posts_indexed (author_id) USING 'sai';

-- by-author: the query gets its own table, partitioned by what it asks for and ordered the way it reads.
-- Every message is written twice, to its channel and to its author.
CREATE TABLE IF NOT EXISTS chat.posts (
    channel_id bigint,
    message_id timeuuid,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);
CREATE TABLE IF NOT EXISTS chat.posts_by_author (
    author_id  bigint,
    message_id timeuuid,
    channel_id bigint,
    content    text,
    PRIMARY KEY ((author_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);

-- Episode 3: two copies of every profile, placed two ways. The nodes sit in two racks: cassandra-1 and
-- cassandra-2 in r1, cassandra-3 in r2 (GossipingPropertyFileSnitch reads them from cassandra-rackdc.properties).
-- simple-strategy: walk the ring clockwise from the key's token and take the next two nodes. Racks are ignored,
-- so some keys get both copies in r1.
CREATE KEYSPACE IF NOT EXISTS placement_simple WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 2};
CREATE TABLE IF NOT EXISTS placement_simple.profiles (
    user_id bigint PRIMARY KEY,
    name    text
);
-- network-topology: the same walk, but it skips nodes in a rack that already holds a copy while another rack
-- has none, so the two copies are always in different racks.
CREATE KEYSPACE IF NOT EXISTS placement_racks WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 2};
CREATE TABLE IF NOT EXISTS placement_racks.profiles (
    user_id bigint PRIMARY KEY,
    name    text
);

-- Episodes 4 and 5: a user's display name, three copies (one per node). The strategies differ only in the
-- consistency level they ask for on each write and read.
CREATE KEYSPACE IF NOT EXISTS accounts WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 3};
CREATE TABLE IF NOT EXISTS accounts.display_names (
    user_id bigint PRIMARY KEY,
    name    text
);
-- No speculative retry here (the default is '99p'): when one replica is slower than usual, a read would also ask
-- another and take the first answer. Episodes 4 and 5 read "through cassandra-3" to see cassandra-3's own copy; a
-- speculated answer from a fresher replica would hide a stale copy. A separate statement so an existing table gets it.
ALTER TABLE accounts.display_names WITH speculative_retry = 'NONE';

-- Episodes 6, 8 and 8b: the ticketing app. Two copies of every partition (in different racks), so on three nodes
-- a partition lives on two of them: episode 8b counts writes that arrive at a node holding no copy.
CREATE KEYSPACE IF NOT EXISTS tickets WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 2};

-- Episode 6: who holds each seat while they pay. One row per seat; whoever writes it holds the seat.
CREATE TABLE IF NOT EXISTS tickets.seat_holds (
    event_id bigint,
    seat     text,
    holder   bigint,
    PRIMARY KEY ((event_id), seat)
);

-- Episode 7: a job queue, one partition per queue, oldest job first. Taking a job deletes it.
CREATE KEYSPACE IF NOT EXISTS jobs WITH replication = {'class': 'NetworkTopologyStrategy', 'dc1': 3};
CREATE TABLE IF NOT EXISTS jobs.queue (
    queue_id text,
    job_id   timeuuid,
    payload  text,
    PRIMARY KEY ((queue_id), job_id)
) WITH CLUSTERING ORDER BY (job_id ASC);
-- cursor: how far each queue's consumer has got. Reads start after it, past the deleted jobs.
CREATE TABLE IF NOT EXISTS jobs.cursors (
    queue_id     text PRIMARY KEY,
    done_through timeuuid
);

-- Episode 8: browsing an event's tickets. Two pages: the venue map (each section's seats left and cheapest
-- price) and a section's seats.
-- event-partition: one partition per event, holding every ticket; the venue map adds them up on every view.
CREATE TABLE IF NOT EXISTS tickets.tickets_by_event (
    event_id   bigint,
    section_id int,
    seat_id    int,
    price      int,
    PRIMARY KEY ((event_id), section_id, seat_id)
);
-- section-summary: one partition per section of an event, plus one small row per section with its totals,
-- kept in step by the app (and by a logged batch when a seat sells). Episode 8b loads tickets_by_section.
CREATE TABLE IF NOT EXISTS tickets.tickets_by_section (
    event_id   bigint,
    section_id int,
    seat_id    int,
    price      int,
    PRIMARY KEY ((event_id, section_id), seat_id)
);
CREATE TABLE IF NOT EXISTS tickets.event_sections (
    event_id    bigint,
    section_id  int,
    available   int,
    price_floor int,
    PRIMARY KEY ((event_id), section_id)
);

-- Episode 9: Discord's message store. Ids are Snowflakes (a bigint: milliseconds since 2015-01-01, then a
-- sequence), so they sort by time; a channel's id is the Snowflake of its creation.
-- channel-partition: Discord's first schema, one partition per channel, however long it lives.
CREATE TABLE IF NOT EXISTS chat.channel_messages (
    channel_id bigint,
    message_id bigint,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);
-- channel-bucket: Discord's fix, a 10-day bucket in the partition key, so a partition holds at most ten days of
-- one channel.
CREATE TABLE IF NOT EXISTS chat.channel_messages_by_bucket (
    channel_id bigint,
    bucket     int,
    message_id bigint,
    author_id  bigint,
    content    text,
    PRIMARY KEY ((channel_id, bucket), message_id)
) WITH CLUSTERING ORDER BY (message_id DESC);
