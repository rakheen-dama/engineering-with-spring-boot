-- Episode 7b: the role the app instances log in as (directly, or through PgBouncer). Not a superuser, so
-- it cannot use the slots Postgres reserves for superusers (superuser_reserved_connections, 3 by default).
-- A demo password: compose and the tests use it, nothing else does.
CREATE ROLE app LOGIN PASSWORD 'app';
