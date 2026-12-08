package com.engineeringwithspringboot.elasticsearch.refresh;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code refresh=true}: correct, but every write forces a refresh, which writes a new tiny segment
 * for merges to clean up. Elasticsearch's own docs say to do this only after careful thought.
 */
@Component("refresh-every-write")
class RefreshEveryWrite extends RefreshPolicyWrites {

    RefreshEveryWrite(ElasticsearchClient client, Indices indices) {
        super(client, indices, Refresh.True);
    }
}
