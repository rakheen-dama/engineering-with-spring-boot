package com.engineeringwithspringboot.elasticsearch.concurrency;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ✅ Optimistic concurrency: write only if the document is still at the {@code _seq_no} and
 * {@code _primary_term} we read. If someone got there first, Elasticsearch answers 409 and we re-read.
 * (The old {@code ?version=N} form is refused for this since 7.0; it only works with external versions.)
 */
@Component("seq-no")
class SeqNoConditionalPut extends StockSeller {

    SeqNoConditionalPut(ElasticsearchClient client, Indices indices) {
        super(client, indices);
    }

    @Override
    public void sellOne(String bookId) throws IOException {
        while (true) {
            var read = client.get(g -> g.index(INDEX).id(bookId), StockedBook.class);
            var book = read.source();
            var sold = new StockedBook(book.id(), book.title(), book.stock() - 1);
            try {
                client.index(i -> i.index(INDEX).id(bookId).document(sold)
                        .ifSeqNo(read.seqNo())
                        .ifPrimaryTerm(read.primaryTerm()));
                return;
            } catch (ElasticsearchException e) {
                if (e.status() != 409) throw e; // version_conflict_engine_exception: someone sold first, retry
            }
        }
    }
}
