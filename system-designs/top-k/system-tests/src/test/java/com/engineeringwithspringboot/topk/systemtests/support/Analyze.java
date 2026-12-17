package com.engineeringwithspringboot.topk.systemtests.support;

import java.sql.SQLException;

/** Refreshes the planner's statistics on every shard, as autovacuum's ANALYZE would after a load. */
public final class Analyze {

    private Analyze() {
    }

    public static void shards(SystemUnderTest system) throws SQLException {
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement()) {
                statement.execute("ANALYZE");
            }
        }
    }
}
