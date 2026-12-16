-- Debezium's heartbeat table. WAL is shared by every database on this server; the slot moves on only when Debezium
-- confirms a position, and it confirms one only on a change in this database. While payments are quiet and the other
-- services write (reconciliation, webhooks), the slot would hold all of their WAL. Every heartbeat
-- (heartbeat.interval.ms) Debezium runs heartbeat.action.query, an UPDATE of this one row, which gives it a change to
-- confirm. In the publication, so the change reaches Debezium; not in table.include.list, so no topic gets it.
-- https://debezium.io/documentation/reference/stable/connectors/postgresql.html#postgresql-wal-disk-space
CREATE TABLE cdc_heartbeat (
    id int PRIMARY KEY,
    at timestamptz NOT NULL
);
INSERT INTO cdc_heartbeat VALUES (1, now());
ALTER PUBLICATION payments ADD TABLE cdc_heartbeat;
GRANT SELECT, UPDATE ON cdc_heartbeat TO payments_cdc;   -- the only write Debezium's user may make
