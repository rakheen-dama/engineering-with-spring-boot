package com.engineeringwithspringboot.elasticsearch.pagination;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch.core.search.Hit;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * ✅ Point in time + {@code search_after}: the PIT pins the segments that existed when the walk began,
 * so every page reads the same snapshot while writes carry on. Pinned segments can't be merged away,
 * so keep {@code keep_alive} short and always close the PIT.
 */
@Component("pit")
class PointInTime implements Pager {

    private final ElasticsearchClient client;

    PointInTime(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public List<String> walk(int pageSize, BetweenPages betweenPages) throws IOException {
        var pitId = client.openPointInTime(p -> p.index(INDEX).keepAlive(k -> k.time("1m"))).id();
        try {
            var ids = new ArrayList<String>();
            List<FieldValue> bookmark = List.of();
            for (int page = 0; ; page++) {
                var after = bookmark;
                var hits = client.search(s -> {
                    s.pit(p -> p.id(pitId).keepAlive(k -> k.time("1m"))) // no index: the PIT names it
                            .size(pageSize)
                            .sort(o -> o.field(f -> f.field("price").order(SortOrder.Asc)))
                            .sort(o -> o.field(f -> f.field("id").order(SortOrder.Asc)));
                    if (!after.isEmpty()) s.searchAfter(after);
                    return s;
                }, PagedBook.class).hits().hits();
                hits.stream().map(Hit::id).forEach(ids::add);
                if (hits.size() < pageSize) return ids;
                bookmark = hits.getLast().sort();
                betweenPages.afterPage(page);
            }
        } finally {
            client.closePointInTime(c -> c.id(pitId));
        }
    }
}
