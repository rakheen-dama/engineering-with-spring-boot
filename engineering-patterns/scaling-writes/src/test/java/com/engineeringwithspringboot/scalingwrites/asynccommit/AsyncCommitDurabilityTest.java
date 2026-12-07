package com.engineeringwithspringboot.scalingwrites.asynccommit;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.split.SplitEngagementStrategy;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Episode 4b: the likes were acknowledged while their WAL was still in memory, and died with it. */
@Tag("known-broken")
class AsyncCommitDurabilityTest extends DurabilityContractTest {

    @Override
    protected String strategyKey() {
        return "async-commit";
    }

    @Override
    protected EngagementStrategy strategy(DataSource dataSource) {
        var jdbc = JdbcClient.create(dataSource);
        var split = new SplitEngagementStrategy(jdbc, new MetricsReader(jdbc));
        return new AsyncCommitEngagementStrategy(split, jdbc, new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    }
}
