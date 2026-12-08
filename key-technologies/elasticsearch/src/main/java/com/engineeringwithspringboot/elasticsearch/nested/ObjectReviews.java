package com.engineeringwithspringboot.elasticsearch.nested;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * ❌ An array of plain objects. Lucene has no notion of "an object inside an array": the book is stored as
 * {@code reviews.user: [reader1, reader2]} and {@code reviews.rating: [2, 5]}, two unrelated lists.
 * So reader1's 2-star review plus reader2's 5-star review matches "reader1 rated it at least 4".
 */
@Component("object")
class ObjectReviews implements ReviewSearch {

    private final ElasticsearchClient client;
    private final Indices indices;

    ObjectReviews(ElasticsearchClient client, Indices indices) {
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
                        "type": "object",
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
                .query(q -> q.bool(b -> b
                        .filter(f -> f.term(t -> t.field("reviews.user").value(user)))
                        .filter(f -> f.range(r -> r.number(n -> n.field("reviews.rating").gte((double) minRating)))))),
                ReviewedBook.class).hits().hits().stream().map(Hit::id).toList();
    }
}
