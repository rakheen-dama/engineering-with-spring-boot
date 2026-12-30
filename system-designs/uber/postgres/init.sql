-- One database server, separate owners. ride-service owns `rides`; location-service owns `locations`, which only episode
-- 3's two Postgres options use (positions live in Redis). Neither user may connect to the other's: "no service reads
-- another's database" is enforced by Postgres, not by convention. Runs once, when the compose volume is new
-- (docker-entrypoint-initdb.d); the system tests run it too, then create each system's own databases.

-- For episode 3's gist-batched option. Only a superuser may install earthdistance, so it goes into the template, and
-- every database created below (and by the system tests) has it.
\connect template1
CREATE EXTENSION cube;
CREATE EXTENSION earthdistance;
\connect postgres

CREATE ROLE ride LOGIN PASSWORD 'ride';
CREATE ROLE location LOGIN PASSWORD 'location';

CREATE DATABASE rides OWNER ride;
CREATE DATABASE locations OWNER location;

REVOKE CONNECT ON DATABASE rides FROM PUBLIC;
REVOKE CONNECT ON DATABASE locations FROM PUBLIC;
GRANT CONNECT ON DATABASE rides TO ride;
GRANT CONNECT ON DATABASE locations TO location;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
