package com.engineeringwithspringboot.elasticsearch.hotfields;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Script;
import co.elastic.clients.json.JsonData;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ✅ Add likes up in memory and write each book's total once per flush, all books in one {@code _bulk}.
 * N likes cost one re-index per book per second instead of N.
 * Trade-off: likes still in the buffer are lost if the process dies (as in scaling-writes' batch-memory),
 * and so is a drained batch whose {@code _bulk} fails: at most once, never double-counted.
 * Fine for a popularity signal, not for money.
 */
@Component("buffered-bulk")
class BufferedBulk extends LikeCounter {

    private final ConcurrentHashMap<String, Long> pending = new ConcurrentHashMap<>();

    BufferedBulk(ElasticsearchClient client, Indices indices) {
        super(client, indices);
    }

    @Override
    public void like(String bookId) {
        pending.merge(bookId, 1L, Long::sum);
    }

    @Override
    @Scheduled(fixedDelayString = "${bookstore.likes.flush-interval}")
    public synchronized void flush() throws IOException {
        Map<String, Long> batch = new HashMap<>();
        for (var bookId : pending.keySet()) {
            var likes = pending.remove(bookId); // atomic: a like arriving now starts a fresh entry
            if (likes != null) batch.put(bookId, likes);
        }
        if (batch.isEmpty()) return;

        var response = client.bulk(b -> {
            batch.forEach((bookId, likes) -> b.operations(op -> op.update(u -> u
                    .index(INDEX).id(bookId).retryOnConflict(10)
                    .action(a -> a.script(Script.of(s -> s
                            .source(src -> src.scriptString("ctx._source.likes += params.n"))
                            .params("n", JsonData.of(likes))))))));
            return b;
        });
        if (response.errors()) throw new IllegalStateException("bulk like flush failed: " + response.items());
    }
}
