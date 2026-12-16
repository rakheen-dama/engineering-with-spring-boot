-- One database and one user per service. A user owns its own database and may connect to no other:
-- "no service reads another's database" is enforced by Postgres, not by convention.
-- Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system tests run it too.

CREATE ROLE ingestion LOGIN PASSWORD 'ingestion';
CREATE DATABASE ingestion OWNER ingestion;
REVOKE CONNECT ON DATABASE ingestion FROM PUBLIC;

CREATE ROLE media LOGIN PASSWORD 'media';
CREATE DATABASE media OWNER media;
REVOKE CONNECT ON DATABASE media FROM PUBLIC;

CREATE ROLE feed LOGIN PASSWORD 'feed';
CREATE DATABASE feed OWNER feed;
REVOKE CONNECT ON DATABASE feed FROM PUBLIC;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
