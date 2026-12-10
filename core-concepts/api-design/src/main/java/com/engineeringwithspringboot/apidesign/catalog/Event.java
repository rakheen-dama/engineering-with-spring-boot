package com.engineeringwithspringboot.apidesign.catalog;

import java.time.OffsetDateTime;

public record Event(long id, long venueId, String name, String description, OffsetDateTime startsAt,
                    OffsetDateTime createdAt) {
}
