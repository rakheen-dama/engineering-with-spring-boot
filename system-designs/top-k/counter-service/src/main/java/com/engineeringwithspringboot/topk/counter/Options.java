package com.engineeringwithspringboot.topk.counter;

import com.engineeringwithspringboot.topk.counter.consume.BatchedIngest;
import com.engineeringwithspringboot.topk.counter.consume.Ingest;
import com.engineeringwithspringboot.topk.counter.consume.PerViewIngest;
import com.engineeringwithspringboot.topk.counter.consume.Shards;
import com.engineeringwithspringboot.topk.counter.consume.Timestamps;
import com.engineeringwithspringboot.topk.counter.sketch.SketchCounts;
import com.engineeringwithspringboot.topk.counter.store.ContinuousAggregates;
import com.engineeringwithspringboot.topk.counter.store.Counts;
import com.engineeringwithspringboot.topk.counter.store.ExactCounts;
import com.engineeringwithspringboot.topk.counter.store.HourRows;
import com.engineeringwithspringboot.topk.counter.store.MinuteSum;
import com.engineeringwithspringboot.topk.counter.store.RollingHour;
import com.engineeringwithspringboot.topk.counter.store.Rollups;
import com.engineeringwithspringboot.topk.counter.store.RunningSum;
import com.engineeringwithspringboot.topk.counter.store.ShardDatabases;
import com.engineeringwithspringboot.topk.counter.store.TumblingRollingHour;
import com.engineeringwithspringboot.topk.counter.store.WindowLayout;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.InstantSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/** The episodes' options, each chosen by one property (CounterProperties). */
@Configuration
class Options {

    @Bean
    Shards shards(CounterProperties properties) {
        return new Shards(properties.database().urls().size());
    }

    @Bean
    Ingest ingest(CounterProperties properties, Shards shards) {
        return switch (properties.ingest()) {
            case PER_VIEW -> new PerViewIngest(shards);
            case BATCHED -> new BatchedIngest(shards, properties.flushInterval(), properties.flushMaxViews());
        };
    }

    @Bean
    Timestamps timestamps(CounterProperties properties, InstantSource clock) {
        return switch (properties.time()) {
            case ARRIVAL -> Timestamps.arrival(clock);
            case EVENT -> Timestamps.event();
        };
    }

    @Bean
    Counts counts(CounterProperties properties, ObjectProvider<ShardDatabases> databases,
                  ObjectProvider<StatefulRedisConnection<String, String>> redis, InstantSource clock) {
        if (properties.mode() == CounterProperties.Mode.CMS) {
            return new SketchCounts(redis.getObject().sync(), properties.redis().prefix(), properties.cms(),
                    properties.keep(), clock);
        }
        var layout = switch (properties.windows()) {
            case HOUR_ROWS -> new HourRows();
            case ROLLUPS -> new Rollups();
            case CONTINUOUS_AGGREGATES -> new ContinuousAggregates();
        };
        return new ExactCounts(databases.getObject(), layout, rollingHour(properties, layout),
                properties.offsets() == CounterProperties.Offsets.DATABASE, properties.topics().views(),
                properties.dedupe() == CounterProperties.Dedupe.REQUEST_KEY ? properties.dedupeWindow() : null);
    }

    private static RollingHour rollingHour(CounterProperties properties, WindowLayout layout) {
        return switch (properties.rollingHour()) {
            case TUMBLING -> new TumblingRollingHour(layout);
            case MINUTE_SUM -> new MinuteSum();
            case RUNNING -> new RunningSum();
        };
    }

    /** Episode 10 only: counter-service's own Redis user, which may touch keys under approx:* and nothing else. */
    @Bean(destroyMethod = "shutdown")
    @Lazy
    RedisClient redisClient(CounterProperties properties) {
        var redis = properties.redis();
        return RedisClient.create(RedisURI.builder(RedisURI.create(redis.uri()))
                .withAuthentication(redis.username(), redis.password().toCharArray())
                .withTimeout(redis.timeout()).build());
    }

    @Bean(destroyMethod = "close")
    @Lazy
    StatefulRedisConnection<String, String> redisConnection(RedisClient client) {
        return client.connect();
    }
}
