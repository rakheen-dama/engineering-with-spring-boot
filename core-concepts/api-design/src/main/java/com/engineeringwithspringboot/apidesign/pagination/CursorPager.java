package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.db.Query;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Keyset pagination: "the next 20 rows older than the last one you saw". The cursor names a row, not a position,
 * so inserts and deletes elsewhere do not move it, and the index on {@code (created_at DESC, id DESC)} starts
 * reading right at the bookmark: page 500 reads 21 rows, like page 1. The price: no "jump to page 7".
 */
@Component("cursor")
class CursorPager implements EventPager {

    @Override
    public Query query(PageRequest request) {
        var filter = VenueFilter.of(request);
        if (request.cursor() == null) {
            return new Query("""
                    SELECT id, venue_id, name, starts_at, created_at FROM events
                    WHERE true %s
                    ORDER BY created_at DESC, id DESC
                    LIMIT ?
                    """.formatted(filter.sql()), filter.params(List.of(), request.cappedLimit() + 1));
        }
        var after = Cursor.decode(request.cursor());
        return new Query("""
                SELECT id, venue_id, name, starts_at, created_at FROM events
                WHERE (created_at, id) < (?, ?) %s
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """.formatted(filter.sql()),
                filter.params(List.of(after.createdAt(), after.id()), request.cappedLimit() + 1));
    }

    @Override
    public Page page(PageRequest request, List<EventSummary> rows) {
        int limit = request.cappedLimit();
        if (rows.size() <= limit) return new Page(rows, null);
        var last = rows.get(limit - 1);
        return new Page(rows.subList(0, limit), "cursor=%s&limit=%d".formatted(Cursor.after(last).encode(), limit));
    }
}
