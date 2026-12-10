package com.engineeringwithspringboot.apidesign.pagination;

import java.time.OffsetDateTime;

/** One row of the events list. */
public record EventSummary(long id, long venueId, String name, OffsetDateTime startsAt, OffsetDateTime createdAt) {
}
