package com.engineeringwithspringboot.apidesign.pagination;

import java.util.ArrayList;
import java.util.List;

/** The optional {@code ?venueId=} filter as SQL: {@code AND venue_id = ?}, or nothing. */
record VenueFilter(String sql, List<Object> params) {

    static VenueFilter of(PageRequest request) {
        return request.venueId() == null
                ? new VenueFilter("", List.of())
                : new VenueFilter("AND venue_id = ?", List.of(request.venueId()));
    }

    /** {@code before}, then the filter's parameter (if any), then {@code after}, in the order the SQL uses them. */
    List<Object> params(List<Object> before, Object... after) {
        var all = new ArrayList<Object>(before);
        all.addAll(params);
        all.addAll(List.of(after));
        return all;
    }
}
