package com.engineeringwithspringboot.elasticsearch.mapping;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ✅ Map only what you search, as the type you search it with.
 * {@code author} is a {@code keyword} (exact match), {@code dynamic: strict} rejects surprise fields,
 * and free-form attributes go into one {@code flattened} field: searchable by key, one field in the mapping.
 */
@Component("explicit")
class ExplicitMapping extends ListingQueries {

    private final Indices indices;

    ExplicitMapping(ElasticsearchClient client, Indices indices) {
        super(client);
        this.indices = indices;
    }

    @Override
    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": {
                    "dynamic": "strict",
                    "properties": {
                      "id":         { "type": "keyword" },
                      "title":      { "type": "text" },
                      "author":     { "type": "keyword" },
                      "attributes": { "type": "flattened" }
                    }
                  }
                }
                """);
    }
}
