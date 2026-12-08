package com.engineeringwithspringboot.elasticsearch.sync;

import java.math.BigDecimal;

/** The search copy of a row in Postgres' {@code book} table. */
public record SyncedBook(long id, String title, BigDecimal price) {
}
