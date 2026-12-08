package com.engineeringwithspringboot.elasticsearch.refresh;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.engineeringwithspringboot.elasticsearch.Indices;
import com.engineeringwithspringboot.elasticsearch.basics.Book;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;

/**
 * ✅ When the read-back is by id, don't search: {@code GET /_doc/<id>} is real-time by default
 * and sees the latest write without waiting for, or forcing, a search refresh.
 */
@Component("get-by-id")
class GetById extends RefreshPolicyWrites {

    GetById(ElasticsearchClient client, Indices indices) {
        super(client, indices, Refresh.False);
    }

    @Override
    public Optional<Book> find(String id) throws IOException {
        var response = client.get(g -> g.index(INDEX).id(id), Book.class);
        return response.found() ? Optional.ofNullable(response.source()) : Optional.empty();
    }
}
