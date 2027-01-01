package com.engineeringwithspringboot.showcase.topk.loancounter;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code counter.*} part of loan-counter.yaml, which says what each is for. */
@ConfigurationProperties("counter")
public record CounterProperties(Database database, Topics topics, ZoneId timeZone, String openingFigures, Duration sumFor,
                                Duration publishEvery, int keep, Duration oldest, Duration clockAllowance, Duration keepKeys,
                                Duration keepMinutes, Duration keepHours) {

    public CounterProperties {
        if (database.urls().size() > topics.partitions()) {
            throw new IllegalStateException("each partition is counted on one shard, but there are " + topics.partitions()
                    + " partitions and " + database.urls().size() + " shards");
        }
        if (keepKeys.compareTo(oldest) <= 0) {
            throw new IllegalStateException("a loan may come again after " + oldest + ", but its request's key is kept for " + keepKeys);
        }
    }

    /** @param urls the shards, in order */
    public record Database(List<String> urls, String username, String password, int poolSize, Duration connectionTimeout,
                           Duration socketTimeout) {

        public Database {
            Secrets.require("COUNTER_DB_PASSWORD", password);
        }

        @Override
        public String toString() {
            return "Database[" + urls + " as " + username + "]";
        }
    }

    public record Topics(String loans, String snapshots, boolean create, int partitions, short replicas, Duration retention) {
    }
}
