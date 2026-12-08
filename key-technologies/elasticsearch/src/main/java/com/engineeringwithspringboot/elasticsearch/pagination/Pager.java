package com.engineeringwithspringboot.elasticsearch.pagination;

import java.io.IOException;
import java.util.List;

/**
 * Episode 7: walk every book in the catalogue, cheapest first, one page at a time
 * (an export, a "show all" screen, a re-index job).
 */
public interface Pager {

    String INDEX = "catalog";

    /** Called after each page, e.g. to let other writers in. */
    @FunctionalInterface
    interface BetweenPages {
        void afterPage(int page) throws IOException;
    }

    /** Ids in the order the pages returned them. */
    List<String> walk(int pageSize, BetweenPages betweenPages) throws IOException;
}
