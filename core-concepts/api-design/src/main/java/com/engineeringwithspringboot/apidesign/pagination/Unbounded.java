package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.db.Query;
import java.util.List;
import org.springframework.stereotype.Component;

/** ❌ The list that works with 50 rows in development: everything, every time. {@code limit} is ignored. */
@Component("unbounded")
class Unbounded implements EventPager {

    @Override
    public Query query(PageRequest request) {
        var filter = VenueFilter.of(request);
        return new Query("""
                SELECT id, venue_id, name, starts_at, created_at FROM events
                WHERE true %s
                ORDER BY created_at DESC, id DESC
                """.formatted(filter.sql()), filter.params(List.of()));
    }

    @Override
    public Page page(PageRequest request, List<EventSummary> rows) {
        return new Page(rows, null);
    }
}
