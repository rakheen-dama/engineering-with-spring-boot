-- The image creates the extension in POSTGRES_DB already; this makes the schema say so.
CREATE EXTENSION IF NOT EXISTS timescaledb;

-- The synthetic fleet every episode loads. CPU % of host n at time t: a six-hour wave, offset per host,
-- rounded to 0.1 as an agent would report it. Deterministic, so a test can recompute any answer from it.
CREATE FUNCTION fleet_usage(t timestamptz, host int) RETURNS double precision
    LANGUAGE sql IMMUTABLE
    RETURN round((45 + 30 * sin(2 * pi() * extract(epoch FROM t) / 21600 + host) + host)::numeric, 1)::double precision;

-- Episodes 5 and 9: an overloaded agent backs off. At 70 % or more it reports every 30 s instead of every 10 s,
-- so busy minutes hold fewer samples than quiet ones.
CREATE FUNCTION fleet_reports(t timestamptz, host int) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    RETURN fleet_usage(t, host) < 70 OR extract(epoch FROM t)::bigint % 30 = 0;

-- Episodes 3 and 4: the id of the request host n served at time t. One per sample: a high-cardinality value.
CREATE FUNCTION fleet_request_id(t timestamptz, host int) RETURNS text
    LANGUAGE sql IMMUTABLE
    RETURN md5(extract(epoch FROM t)::bigint || '/' || host);
