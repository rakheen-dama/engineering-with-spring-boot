package com.engineeringwithspringboot.elasticsearch.hotfields;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.Indices;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * ❌ One scripted {@code _update} per like. The count is right (episode 5), but each like re-indexes
 * the whole book: a new Lucene document, a soft-deleted old one, and more work for merges.
 */
@Component("per-event-update")
class PerEventUpdate extends LikeCounter {

    PerEventUpdate(ElasticsearchClient client, Indices indices) {
        super(client, indices);
    }

    @Override
    public void like(String bookId) throws IOException {
        client.update(u -> u.index(INDEX).id(bookId)
                .script(s -> s.source(src -> src.scriptString("ctx._source.likes += 1")))
                .retryOnConflict(100), PopularBook.class);
    }
}
