-- counter-service is the only service with a database: four shard databases (episode 7 spreads videos over them),
-- owned by its own user. No other user may connect to them: "no service reads another's database" is enforced by
-- Postgres, not by convention. Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system
-- tests run it too, then create each system's own shard databases from template1.

-- TimescaleDB in template1, so every database created afterwards (the shards here, a test system's shards) has it:
-- counter-service's migrations create hypertables and continuous aggregates as the counter user, not a superuser.
\connect template1
CREATE EXTENSION IF NOT EXISTS timescaledb;
\connect postgres

CREATE ROLE counter LOGIN PASSWORD 'counter';

CREATE DATABASE counter_0 OWNER counter;
CREATE DATABASE counter_1 OWNER counter;
CREATE DATABASE counter_2 OWNER counter;
CREATE DATABASE counter_3 OWNER counter;
REVOKE CONNECT ON DATABASE counter_0 FROM PUBLIC;
REVOKE CONNECT ON DATABASE counter_1 FROM PUBLIC;
REVOKE CONNECT ON DATABASE counter_2 FROM PUBLIC;
REVOKE CONNECT ON DATABASE counter_3 FROM PUBLIC;
GRANT CONNECT ON DATABASE counter_0, counter_1, counter_2, counter_3 TO counter;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
