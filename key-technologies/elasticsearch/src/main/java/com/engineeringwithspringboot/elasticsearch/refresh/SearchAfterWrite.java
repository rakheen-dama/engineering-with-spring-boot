package com.engineeringwithspringboot.elasticsearch.refresh;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

/** ❌ {@code refresh=false} (the default), then search: the book is not there until the next refresh, up to 1s later. */
@Component("search-after-write")
class SearchAfterWrite extends RefreshPolicyWrites {

    SearchAfterWrite(ElasticsearchClient client, Indices indices) {
        super(client, indices, Refresh.False);
    }
}
