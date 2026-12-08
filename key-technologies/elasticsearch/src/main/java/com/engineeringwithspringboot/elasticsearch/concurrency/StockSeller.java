package com.engineeringwithspringboot.elasticsearch.concurrency;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;

import java.io.IOException;

/** Episode 5: many buyers take one copy each from the same book document at the same time. */
public abstract class StockSeller {

    public static final String INDEX = "stock";

    protected final ElasticsearchClient client;
    private final Indices indices;

    protected StockSeller(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": { "properties": { "id": { "type": "keyword" }, "title": { "type": "text" }, "stock": { "type": "integer" } } }
                }
                """);
    }

    public void restock(StockedBook book) throws IOException {
        client.index(i -> i.index(INDEX).id(book.id()).document(book));
    }

    /** Take one copy. */
    public abstract void sellOne(String bookId) throws IOException;
}
