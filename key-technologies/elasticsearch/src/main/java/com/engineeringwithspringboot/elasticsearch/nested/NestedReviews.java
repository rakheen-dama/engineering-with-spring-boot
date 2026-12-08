package com.engineeringwithspringboot.elasticsearch.nested;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * ✅ {@code nested}: each review is indexed as its own hidden Lucene document next to the book,
 * and a {@code nested} query requires every condition to match inside one review.
 * The price: one book with 3 reviews is 4 Lucene documents.
 */
@Component("nested")
class NestedReviews implements ReviewSearch {

    private final ElasticsearchClient client;
    private final Indices indices;

    NestedReviews(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    @Override
    public void createIndex() throws IOException {
        indices.recreate(INDEX, """
                {
                  "settings": { "number_of_shards": 1, "number_of_replicas": 0 },
                  "mappings": {
                    "properties": {
                      "title":   { "type": "text" },
                      "reviews": {
                        "type": "nested",
                        "properties": {
                          "user":    { "type": "keyword" },
                          "rating":  { "type": "integer" },
                          "comment": { "type": "text" }
                        }
                      }
                    }
                  }
                }
                """);
    }

    @Override
    public void addAll(List<ReviewedBook> books) throws IOException {
        ReviewedBooks.bulk(client, books);
    }

    @Override
    public List<String> ratedAtLeast(String user, int minRating) throws IOException {
        return client.search(s -> s.index(INDEX)
                .query(q -> q.nested(n -> n
                        .path("reviews")
                        .query(inner -> inner.bool(b -> b
                                .filter(f -> f.term(t -> t.field("reviews.user").value(user)))
                                .filter(f -> f.range(r -> r.number(num -> num.field("reviews.rating").gte((double) minRating)))))))),
                ReviewedBook.class).hits().hits().stream().map(Hit::id).toList();
    }
}
