package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.db.Query;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code LIMIT 20 OFFSET 40}: skip 40 rows, return 20. Simple, and lets a client jump to page 7, but the 40 is
 * counted again on every request: a row inserted above it shifts every later page down (the client sees a row
 * twice), a row deleted above it shifts them up (the client never sees one). And Postgres must read all 40
 * skipped rows to throw them away, so page 500 reads 10,000 rows to return 20.
 */
@Component("offset")
class OffsetPager implements EventPager {

    @Override
    public Query query(PageRequest request) {
        int offset = request.offset() == null ? 0 : Math.max(0, request.offset());
        var filter = VenueFilter.of(request);
        return new Query("""
                SELECT id, venue_id, name, starts_at, created_at FROM events
                WHERE true %s
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """.formatted(filter.sql()), filter.params(List.of(), request.cappedLimit() + 1, offset));
    }

    @Override
    public Page page(PageRequest request, List<EventSummary> rows) {
        int limit = request.cappedLimit();
        int offset = request.offset() == null ? 0 : Math.max(0, request.offset());
        if (rows.size() <= limit) return new Page(rows, null);
        return new Page(rows.subList(0, limit), "offset=%d&limit=%d".formatted(offset + limit, limit));
    }
}
