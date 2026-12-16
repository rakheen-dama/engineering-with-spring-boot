-- One database and one user per service with data of its own. video-service is the only one here: processing-service
-- keeps its state in Temporal and object storage. The user owns its database and may connect to no other.
-- Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system tests run it too.

CREATE ROLE videos LOGIN PASSWORD 'videos';
CREATE DATABASE videos OWNER videos;
REVOKE CONNECT ON DATABASE videos FROM PUBLIC;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
