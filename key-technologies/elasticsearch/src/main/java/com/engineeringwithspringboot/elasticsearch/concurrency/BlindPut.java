package com.engineeringwithspringboot.elasticsearch.concurrency;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ❌ Read the document, change it, PUT the whole thing back. Two buyers who read stock=10 both write 9:
 * a lost update. Elasticsearch accepts every PUT and bumps {@code _version} each time.
 */
@Component("blind-put")
class BlindPut extends StockSeller {

    BlindPut(ElasticsearchClient client, Indices indices) {
        super(client, indices);
    }

    @Override
    public void sellOne(String bookId) throws IOException {
        var book = client.get(g -> g.index(INDEX).id(bookId), StockedBook.class).source();
        var sold = new StockedBook(book.id(), book.title(), book.stock() - 1);
        client.index(i -> i.index(INDEX).id(bookId).document(sold));
    }
}
