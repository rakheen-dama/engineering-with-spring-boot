package com.engineeringwithspringboot.dynamodb.views;

import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;

@Configuration(proxyBeanMethods = false)
class ViewsSchema {

    static final String TABLE = "video-views";

    /**
     * {@code shards}: how many partition keys one video's count is spread over (sharded-counter). At most 100:
     * the count reads them all in one BatchGetItem, which takes up to 100 keys.
     */
    @ConfigurationProperties("ewsb.views")
    record ViewProperties(int shards) {
        ViewProperties {
            if (shards < 1 || shards > 100) throw new IllegalArgumentException("ewsb.views.shards must be 1-100, not " + shards);
        }
    }

    /**
     * Partition key {@code pk}: {@code single/<video>} or {@code sharded/<video>#<shard>}. The strategy prefix keeps
     * the two apart: without it, single-counter's video {@code demo#0} would be sharded-counter's shard 0 of {@code demo}.
     */
    @Bean
    CreateTableRequest videoViewsTable() {
        return simpleTable(TABLE, "pk");
    }
}
