package com.engineeringwithspringboot.elasticsearch.concurrency;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ✅ Send the change, not the result: {@code POST /_update} with a script runs read-modify-write on the
 * primary shard. It still uses sequence numbers inside, so {@code retry_on_conflict} re-runs it if
 * another update lands in between.
 */
@Component("partial-update")
class ScriptedUpdate extends StockSeller {

    ScriptedUpdate(ElasticsearchClient client, Indices indices) {
        super(client, indices);
    }

    @Override
    public void sellOne(String bookId) throws IOException {
        client.update(u -> u.index(INDEX).id(bookId)
                .script(s -> s.source(src -> src.scriptString("ctx._source.stock -= 1")))
                .retryOnConflict(100), StockedBook.class);
    }
}
