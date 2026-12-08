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
 * ❌ (half right) {@code search_after}: the next page starts after the last hit's sort values, so deep pages
 * are as cheap as the first and there is no 10,000 limit. But each page searches the index as it is
 * <em>now</em>: a book added ahead of the bookmark shows up, one moved behind it is never seen.
 */
@Component("search-after")
class SearchAfter implements Pager {

    private final ElasticsearchClient client;

    SearchAfter(ElasticsearchClient client) {
        this.client = client;
    }

    @Override
    public List<String> walk(int pageSize, BetweenPages betweenPages) throws IOException {
        var ids = new ArrayList<String>();
        List<FieldValue> bookmark = List.of();
        for (int page = 0; ; page++) {
            var after = bookmark;
            var hits = client.search(s -> {
                s.index(INDEX).size(pageSize)
                        .sort(o -> o.field(f -> f.field("price").order(SortOrder.Asc)))
                        .sort(o -> o.field(f -> f.field("id").order(SortOrder.Asc))); // unique tie-breaker
                if (!after.isEmpty()) s.searchAfter(after);
                return s;
            }, PagedBook.class).hits().hits();
            hits.stream().map(Hit::id).forEach(ids::add);
            if (hits.size() < pageSize) return ids;
            bookmark = hits.getLast().sort();
            betweenPages.afterPage(page);
        }
    }
}
