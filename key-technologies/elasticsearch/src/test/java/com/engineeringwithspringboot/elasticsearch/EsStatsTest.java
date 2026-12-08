package com.engineeringwithspringboot.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.pagination.Catalog;
import com.engineeringwithspringboot.elasticsearch.pagination.Pager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The measuring stick itself: a contract that reads zero must be able to read more than zero. */
@ElasticsearchIntegrationTest
class EsStatsTest {

    @Autowired EsStats stats;
    @Autowired Catalog catalog;
    @Autowired ElasticsearchClient client;

    @Test
    void anOpenPointInTimeShowsUpAsOpenSearchContexts() throws Exception {
        catalog.createIndex(); // three shards
        long before = stats.openSearchContexts();

        var pitId = client.openPointInTime(p -> p.index(Pager.INDEX).keepAlive(k -> k.time("1m"))).id();
        try {
            assertThat(stats.openSearchContexts() - before).as("one context per shard of the PIT").isEqualTo(3);
        } finally {
            client.closePointInTime(c -> c.id(pitId));
        }
        assertThat(stats.openSearchContexts()).isEqualTo(before);
    }
}
