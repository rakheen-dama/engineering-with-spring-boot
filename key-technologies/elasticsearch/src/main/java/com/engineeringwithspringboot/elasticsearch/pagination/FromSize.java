package com.engineeringwithspringboot.elasticsearch.pagination;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch.core.search.Hit;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * ❌ Page N is {@code from: N * size}. Every shard must collect and sort {@code from + size} hits to
 * return {@code size}, so deep pages cost more and more; past {@code index.max_result_window} (10,000)
 * Elasticsearch refuses. Writes between pages also shift the offsets: books are skipped or repeated.
 */
@Component("from-size")
class FromSize implements Pager {

    private final ElasticsearchClient client;

    FromSize(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public List<String> walk(int pageSize, BetweenPages betweenPages) throws IOException {
        var ids = new ArrayList<String>();
        for (int page = 0; ; page++) {
            int from = page * pageSize;
            var hits = client.search(s -> s.index(INDEX).from(from).size(pageSize)
                    .sort(o -> o.field(f -> f.field("price").order(SortOrder.Asc)))
                    .sort(o -> o.field(f -> f.field("id").order(SortOrder.Asc))), PagedBook.class).hits().hits();
            hits.stream().map(Hit::id).forEach(ids::add);
            if (hits.size() < pageSize) return ids;
            betweenPages.afterPage(page);
        }
    }
}
