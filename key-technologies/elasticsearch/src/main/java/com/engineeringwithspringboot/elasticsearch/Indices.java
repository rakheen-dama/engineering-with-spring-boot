package com.engineeringwithspringboot.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;

/** Creates an index from the same JSON you would send with curl, so settings and mappings read like the docs. */
@Component
public class Indices {

    private final ElasticsearchClient client;

    public Indices(ElasticsearchClient client) {
        this.client = client;
    }

    /** Drops the index if it exists, then creates it with {@code PUT /<index>} and this body. */
    public void recreate(String index, String settingsAndMappings) throws IOException {
        client.indices().delete(d -> d.index(index).ignoreUnavailable(true));
        client.indices().create(c -> c.index(index).withJson(new StringReader(settingsAndMappings)));
    }

    /** {@code POST /<index>/_refresh}: make everything written so far visible to search. */
    public void refresh(String index) throws IOException {
        client.indices().refresh(r -> r.index(index));
    }
}
