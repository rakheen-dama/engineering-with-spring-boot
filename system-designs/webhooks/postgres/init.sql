-- One database and one user per service. A user owns its own database and may connect to no other:
-- "no service reads another's database" is enforced by Postgres, not by convention.
-- Runs once, when the compose volume is new (docker-entrypoint-initdb.d); the system tests run it too.

CREATE ROLE orders LOGIN PASSWORD 'orders';
CREATE DATABASE orders OWNER orders;
REVOKE CONNECT ON DATABASE orders FROM PUBLIC;

CREATE ROLE subscriptions LOGIN PASSWORD 'subscriptions';
CREATE DATABASE subscriptions OWNER subscriptions;
REVOKE CONNECT ON DATABASE subscriptions FROM PUBLIC;

CREATE ROLE delivery LOGIN PASSWORD 'delivery';
CREATE DATABASE delivery OWNER delivery;
REVOKE CONNECT ON DATABASE delivery FROM PUBLIC;

-- The receiver is the customer's application, outside the provider's system. It shares this container only to
-- keep the laptop's memory budget small; its database is just as closed to the provider's services.
CREATE ROLE receiver LOGIN PASSWORD 'receiver';
CREATE DATABASE receiver OWNER receiver;
REVOKE CONNECT ON DATABASE receiver FROM PUBLIC;

-- The default database stays open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
