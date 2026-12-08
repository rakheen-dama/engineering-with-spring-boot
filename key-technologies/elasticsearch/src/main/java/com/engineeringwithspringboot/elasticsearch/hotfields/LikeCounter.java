package com.engineeringwithspringboot.elasticsearch.hotfields;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;

import java.io.IOException;

/**
 * Episode 6: a "likes" count on each book, so search can rank by popularity.
 * Segments are immutable: every update writes a whole new copy of the document and soft-deletes the old one.
 */
public abstract class LikeCounter {

    public static final String INDEX = "likes";

    protected final ElasticsearchClient client;
    private final Indices indices;

    protected LikeCounter(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": { "properties": { "id": { "type": "keyword" }, "title": { "type": "text" }, "likes": { "type": "long" } } }
                }
                """);
    }

    public void add(PopularBook book) throws IOException {
        client.index(i -> i.index(INDEX).id(book.id()).document(book));
    }

    public abstract void like(String bookId) throws IOException;

    /** Write anything still held in memory. */
    public void flush() throws IOException {
    }
}
