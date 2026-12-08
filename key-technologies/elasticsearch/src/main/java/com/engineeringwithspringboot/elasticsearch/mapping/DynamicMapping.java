package com.engineeringwithspringboot.elasticsearch.mapping;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ❌ No mapping: Elasticsearch guesses one from the first documents it sees.
 * Every string becomes {@code text} (analysed) plus a {@code .keyword} sub-field, and every
 * new attribute key a seller invents becomes two new fields, until the index refuses documents.
 */
@Component("dynamic")
class DynamicMapping extends ListingQueries {

    private final Indices indices;

    DynamicMapping(ElasticsearchClient client, Indices indices) {
        super(client);
        this.indices = indices;
    }

    @Override
    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                { "settings": { "number_of_shards": 1, "number_of_replicas": 0 } }
                """);
    }
}
