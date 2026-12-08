package com.engineeringwithspringboot.elasticsearch.nested;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;

import java.io.IOException;
import java.util.List;

final class ReviewedBooks {

    private ReviewedBooks() {
    }

    static void bulk(ElasticsearchClient client, List<ReviewedBook> books) throws IOException {
        var response = client.bulk(b -> {
            b.index(ReviewSearch.INDEX).refresh(Refresh.WaitFor);
            books.forEach(book -> b.operations(op -> op.index(i -> i.id(book.id()).document(book))));
            return b;
        });
        if (response.errors()) throw new IllegalStateException("bulk index failed: " + response.items());
    }
}
