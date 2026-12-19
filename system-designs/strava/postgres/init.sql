-- One database server, separate owners. activity-service owns four shard databases (episode 7 spreads activities over
-- them), leaderboard-service owns its own copy of every activity's distance. Neither user may connect to the other's:
-- "no service reads another's database" is enforced by Postgres, not by convention. Runs once, when the compose volume
-- is new (docker-entrypoint-initdb.d); the system tests run it too, then create each system's own databases.

CREATE ROLE activity LOGIN PASSWORD 'activity';
CREATE ROLE leaderboard LOGIN PASSWORD 'leaderboard';

CREATE DATABASE activity_0 OWNER activity;
CREATE DATABASE activity_1 OWNER activity;
CREATE DATABASE activity_2 OWNER activity;
CREATE DATABASE activity_3 OWNER activity;
CREATE DATABASE leaderboard OWNER leaderboard;

REVOKE CONNECT ON DATABASE activity_0 FROM PUBLIC;
REVOKE CONNECT ON DATABASE activity_1 FROM PUBLIC;
REVOKE CONNECT ON DATABASE activity_2 FROM PUBLIC;
REVOKE CONNECT ON DATABASE activity_3 FROM PUBLIC;
REVOKE CONNECT ON DATABASE leaderboard FROM PUBLIC;
GRANT CONNECT ON DATABASE activity_0, activity_1, activity_2, activity_3 TO activity;
GRANT CONNECT ON DATABASE leaderboard TO leaderboard;

-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
