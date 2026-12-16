-- One database and one user per service. A user owns its own database and may connect to no other:
-- "no service reads another's database" is enforced by Postgres, not by convention.
-- Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system tests run it too.

CREATE ROLE payments LOGIN PASSWORD 'payments';
CREATE DATABASE payments OWNER payments;
REVOKE CONNECT ON DATABASE payments FROM PUBLIC;

-- Debezium's user: it may stream the WAL (REPLICATION) and read the tables payment-service grants it (its Flyway
-- migration), in the payments database only. It owns nothing and writes nothing.
CREATE ROLE payments_cdc LOGIN REPLICATION PASSWORD 'payments_cdc';
GRANT CONNECT ON DATABASE payments TO payments_cdc;

CREATE ROLE vault LOGIN PASSWORD 'vault';
CREATE DATABASE vault OWNER vault;
REVOKE CONNECT ON DATABASE vault FROM PUBLIC;

CREATE ROLE reconciliation LOGIN PASSWORD 'reconciliation';
CREATE DATABASE reconciliation OWNER reconciliation;
REVOKE CONNECT ON DATABASE reconciliation FROM PUBLIC;

CREATE ROLE webhooks LOGIN PASSWORD 'webhooks';
CREATE DATABASE webhooks OWNER webhooks;
REVOKE CONNECT ON DATABASE webhooks FROM PUBLIC;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
