package com.engineeringwithspringboot.apidesign.pagination;

import java.util.List;

/**
 * One page, and how to get the next one: {@code next} holds the query parameters to send back
 * ({@code offset=40&limit=20} or {@code cursor=...&limit=20}), or null on the last page.
 */
public record Page(List<EventSummary> items, String next) {
}
