package com.engineeringwithspringboot.apidesign.pagination;

import java.util.List;

/**
 * One page, and how to get the next one. A pager fills {@code next} with the parameters that move on
 * ({@code offset=40&limit=20} or {@code cursor=...&limit=20}); the controller turns them into the link the client
 * follows, strategy and filter included. Null on the last page.
 */
public record Page(List<EventSummary> items, String next) {
}
