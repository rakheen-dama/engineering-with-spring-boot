package com.engineeringwithspringboot.scalingwrites;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.PostCatalog;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Shared plumbing for the engagement contracts: look up the strategy, make posts. */
@ScalingWritesIntegrationTest
public abstract class EngagementContractSupport {

    /** About 1 KB, like a real post with a caption: big enough that rewriting the row costs something. */
    protected static final String CONTENT = "A post about scaling writes. ".repeat(35);

    @Autowired
    private Map<String, EngagementStrategy> strategies;

    @Autowired
    protected PostCatalog catalog;

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected JdbcClient jdbc;

    /** The {@code ?strategy=} key of the strategy under test. */
    protected abstract String strategyKey();

    protected EngagementStrategy strategy() {
        var strategy = strategies.get(strategyKey());
        if (strategy == null) throw new IllegalStateException("No strategy bean named " + strategyKey());
        return strategy;
    }

    protected List<Long> createPosts(int count) {
        return IntStream.range(0, count).mapToObj(i -> catalog.create(1_000 + i, CONTENT)).toList();
    }
}
