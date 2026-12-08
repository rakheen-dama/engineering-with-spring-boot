package com.engineeringwithspringboot.elasticsearch.refresh;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

/**
 * ✅ {@code refresh=wait_for}: the write returns once the next scheduled refresh has made it visible.
 * Concurrent writers all ride the same refresh; the cost is up to {@code refresh_interval} of latency.
 */
@Component("wait-for")
class WaitForRefresh extends RefreshPolicyWrites {

    WaitForRefresh(ElasticsearchClient client, Indices indices) {
        super(client, indices, Refresh.WaitFor);
    }
}
