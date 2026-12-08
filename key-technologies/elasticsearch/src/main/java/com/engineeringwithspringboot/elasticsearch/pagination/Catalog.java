package com.engineeringwithspringboot.elasticsearch.pagination;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;

/** Seeds the catalogue the pagers walk: three shards, so every page is merged from all of them. */
@Component
public class Catalog {

    private final ElasticsearchClient client;
    private final Indices indices;

    Catalog(ElasticsearchClient client, Indices indices) {
        this.client = client;
        this.indices = indices;
    }

    public void createIndex() throws IOException {
        indices.recreate(Pager.INDEX, """
                {
                  "settings": { "number_of_shards": 3, "number_of_replicas": 0 },
                  "mappings": { "properties": { "id": { "type": "keyword" }, "title": { "type": "text" }, "price": { "type": "integer" } } }
                }
                """);
    }

    /** Books {@code first .. first+count-1}, priced by number. Visible to search when this returns. */
    public void seed(int first, int count) throws IOException {
        for (int start = first; start < first + count; start += 5_000) {
            int from = start, to = Math.min(first + count, start + 5_000);
            save(IntStream.range(from, to).mapToObj(i -> new PagedBook(id(i), "Book " + i, i)).toList());
        }
    }

    public void save(List<PagedBook> books) throws IOException {
        var response = client.bulk(b -> {
            b.index(Pager.INDEX).refresh(Refresh.True);
            books.forEach(book -> b.operations(op -> op.index(i -> i.id(book.id()).document(book))));
            return b;
        });
        if (response.errors()) throw new IllegalStateException("seeding failed: " + response.items());
    }

    public static String id(int n) {
        return "book-%06d".formatted(n);
    }
}
