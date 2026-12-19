package com.engineeringwithspringboot.strava.systemtests.support;

import java.sql.SQLException;

/** The bytes Postgres uses for finished routes: tables, TOAST and indexes, over every shard. */
public final class RouteBytes {

    private static final String STORED = """
            SELECT coalesce(sum(pg_total_relation_size(c.oid)), 0) FROM pg_class c
            WHERE c.relkind = 'r' AND (c.relname = 'route_points' AND EXISTS (SELECT 1 FROM route_points)
               OR c.oid IN (SELECT inhrelid FROM pg_inherits WHERE inhparent = 'routes'::regclass))""";

    private RouteBytes() {
    }

    public static long stored(SystemUnderTest system) throws SQLException {
        long bytes = 0;
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement();
                 var rs = statement.executeQuery(STORED)) {
                rs.next();
                bytes += rs.getLong(1);
            }
        }
        return bytes;
    }
}
