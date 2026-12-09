package com.engineeringwithspringboot.postgres.retention;

import java.time.YearMonth;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Partitioned by month: a whole month is a table of its own. Dropping it deletes its files (and its index's);
 * no row is visited, and the WAL records only the catalog change.
 */
@Component("partition-drop")
class PartitionDrop implements Retention {

    private final JdbcClient jdbc;

    PartitionDrop(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String table() {
        return "events_partitioned";
    }

    @Override
    @Transactional
    public void removeBefore(YearMonth keepFrom) {
        var partitions = jdbc.sql("SELECT relid::text FROM pg_partition_tree('events_partitioned') WHERE isleaf")
                .query(String.class).list();
        for (var month = EventsData.FIRST; month.isBefore(keepFrom); month = month.plusMonths(1)) {
            if (partitions.contains(EventsData.partition(month))) {
                jdbc.sql("DROP TABLE " + EventsData.partition(month)).update();
            }
        }
    }
}
