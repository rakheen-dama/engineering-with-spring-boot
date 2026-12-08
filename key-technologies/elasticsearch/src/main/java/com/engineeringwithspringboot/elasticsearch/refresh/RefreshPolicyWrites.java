package com.engineeringwithspringboot.elasticsearch.refresh;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import com.engineeringwithspringboot.elasticsearch.basics.Book;

import java.io.IOException;
import java.util.Optional;

/**
 * The four strategies differ only in the {@code refresh} parameter on the write and in how they read back.
 * A search sees only segments that a refresh has opened; until then a new document sits in the
 * indexing buffer (and the translog), invisible to {@code _search}.
 */
abstract class RefreshPolicyWrites implements FreshWrites {

    protected final ElasticsearchClient client;
    private final Indices indices;
    private final Refresh refresh;

    RefreshPolicyWrites(ElasticsearchClient client, Indices indices, Refresh refresh) {
        this.client = client;
        this.indices = indices;
        this.refresh = refresh;
    }

    @Override
    public void createIndex() throws IOException {
        // refresh_interval is set explicitly: left unset, a shard with no searches for 30s goes "search idle",
        // skips scheduled refreshes, and makes the next search wait for one - hiding the stale read.
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0, "refresh_interval": "1s" },
                  "mappings": {
                    "properties": {
                      "id": { "type": "keyword" }, "title": { "type": "text" }, "author": { "type": "keyword" },
                      "price": { "type": "float" }, "publishDate": { "type": "date" }, "categories": { "type": "keyword" }
                    }
                  }
                }
                """);
    }

    @Override
    public void save(Book book) throws IOException {
        client.index(i -> i.index(INDEX).id(book.id()).document(book).refresh(refresh));
    }

    /** Search by id: goes through the same searcher as any other query. */
    @Override
    public Optional<Book> find(String id) throws IOException {
        return client.search(s -> s.index(INDEX).query(q -> q.ids(ids -> ids.values(id))), Book.class)
                .hits().hits().stream().findFirst().map(Hit::source);
    }
}
