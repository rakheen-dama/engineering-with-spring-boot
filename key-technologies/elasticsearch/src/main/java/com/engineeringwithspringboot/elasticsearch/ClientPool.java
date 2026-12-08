package com.engineeringwithspringboot.elasticsearch;

import co.elastic.clients.transport.rest5_client.low_level.Rest5ClientBuilder;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.elasticsearch.autoconfigure.Rest5ClientBuilderCustomizer;
import org.springframework.stereotype.Component;

/**
 * The client's connection pool caps how many requests are in flight: 10 per node by default.
 * A {@code refresh=wait_for} write holds its connection until the next refresh (up to 1s), so with
 * the default pool, at most 10 such writes per second get through, however many threads you add (episode 4).
 */
@Component
class ClientPool implements Rest5ClientBuilderCustomizer {

    private final int maxConnections;

    ClientPool(@Value("${bookstore.elasticsearch.max-connections}") int maxConnections) {
        this.maxConnections = maxConnections;
    }

    @Override
    public void customize(Rest5ClientBuilder builder) {
    }

    @Override
    public void customize(PoolingAsyncClientConnectionManagerBuilder pool) {
        pool.setMaxConnPerRoute(maxConnections).setMaxConnTotal(maxConnections);
    }
}
