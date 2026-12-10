package com.engineeringwithspringboot.apidesign.pagination;

import com.engineeringwithspringboot.apidesign.db.Query;

/** Episode 1: one way to hand out the events list, newest first. Beans are named by {@code ?strategy=}. */
public interface EventPager {

    /** The SQL for one page. It asks for one row more than the page, to learn whether another page exists. */
    Query query(PageRequest request);

    /** Turns the rows {@link #query} returned into a page and a link to the next one. */
    Page page(PageRequest request, java.util.List<EventSummary> rows);

}
