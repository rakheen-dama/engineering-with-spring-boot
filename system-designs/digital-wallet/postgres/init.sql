-- One database and one user per service. A user owns its own database and may connect to no other:
-- "no service reads another's database" is enforced by Postgres, not by convention.
-- Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system tests run it too.

CREATE ROLE wallet LOGIN PASSWORD 'wallet';
CREATE DATABASE wallet OWNER wallet;
REVOKE CONNECT ON DATABASE wallet FROM PUBLIC;
-- Episode 12 splits the ledger by user over four databases on this server: shard 0 is `wallet`, these are 1-3.
CREATE DATABASE wallet_shard_1 OWNER wallet;
CREATE DATABASE wallet_shard_2 OWNER wallet;
CREATE DATABASE wallet_shard_3 OWNER wallet;
REVOKE CONNECT ON DATABASE wallet_shard_1 FROM PUBLIC;
REVOKE CONNECT ON DATABASE wallet_shard_2 FROM PUBLIC;
REVOKE CONNECT ON DATABASE wallet_shard_3 FROM PUBLIC;

CREATE ROLE funding LOGIN PASSWORD 'funding';
CREATE DATABASE funding OWNER funding;
REVOKE CONNECT ON DATABASE funding FROM PUBLIC;

CREATE ROLE notification LOGIN PASSWORD 'notification';
CREATE DATABASE notification OWNER notification;
REVOKE CONNECT ON DATABASE notification FROM PUBLIC;

-- The streaming replica (episode 11) copies the whole server as this user; it can read no database.
CREATE ROLE replicator LOGIN REPLICATION PASSWORD 'replicator';

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
