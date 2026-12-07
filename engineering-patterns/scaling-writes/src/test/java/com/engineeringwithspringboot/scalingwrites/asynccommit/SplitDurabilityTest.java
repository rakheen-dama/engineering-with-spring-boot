package com.engineeringwithspringboot.scalingwrites.asynccommit;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.split.SplitEngagementStrategy;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 4b, the baseline: each COMMIT waits for the WAL fsync, so a kill -9 loses nothing. */
class SplitDurabilityTest extends DurabilityContractTest {

    @Override
    protected String strategyKey() {
        return "split";
    }

    @Override
    protected EngagementStrategy strategy(DataSource dataSource) {
        var jdbc = JdbcClient.create(dataSource);
        return new SplitEngagementStrategy(jdbc, new MetricsReader(jdbc));
    }
}
