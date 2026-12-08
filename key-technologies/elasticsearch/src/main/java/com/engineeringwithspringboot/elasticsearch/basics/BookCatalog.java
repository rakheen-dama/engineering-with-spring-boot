package com.engineeringwithspringboot.elasticsearch.basics;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Episode 1: an index, its mapping, and the core write / get / search path. */
@Service
public class BookCatalog {

    public static final String INDEX = "books";

    // The mapping is the index's schema. `text` is split into words for full-text search;
    // `keyword` is kept whole for exact filters, sorting and aggregations.
    static final String SETTINGS_AND_MAPPINGS = """
            {
              "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
              "mappings": {
                "properties": {
                  "id":          { "type": "keyword" },
                  "title":       { "type": "text" },
                  "author":      { "type": "keyword" },
                  "description": { "type": "text" },
                  "price":       { "type": "float" },
                  "publishDate": { "type": "date" },
                  "categories":  { "type": "keyword" }
                }
              }
            }
            """;

    private final ElasticsearchClient client;
    private final Indices indices;

    BookCatalog(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    public void createIndex() throws IOException {
        indices.recreate(INDEX, SETTINGS_AND_MAPPINGS);
    }

    /** {@code PUT /books/_doc/<id>} */
    public Written add(Book book) throws IOException {
        var response = client.index(i -> i.index(INDEX).id(book.id()).document(book));
        return new Written(response.id(), response.version(), response.seqNo(), response.primaryTerm(),
                response.shards().total().intValue(), response.shards().successful().intValue());
    }

    /** {@code GET /books/_doc/<id>} */
    public Optional<Book> get(String id) throws IOException {
        var response = client.get(g -> g.index(INDEX).id(id), Book.class);
        return response.found() ? Optional.ofNullable(response.source()) : Optional.empty();
    }

    /** Full-text match on the title, filtered to a maximum price. Scored by relevance (BM25). */
    public List<Book> search(String titleWords, double maxPrice) throws IOException {
        var response = client.search(s -> s
                .index(INDEX)
                .query(q -> q.bool(b -> b
                        .must(m -> m.match(t -> t.field("title").query(titleWords)))
                        .filter(f -> f.range(r -> r.number(n -> n.field("price").lte(maxPrice)))))), Book.class);
        return response.hits().hits().stream().map(Hit::source).toList();
    }
}
