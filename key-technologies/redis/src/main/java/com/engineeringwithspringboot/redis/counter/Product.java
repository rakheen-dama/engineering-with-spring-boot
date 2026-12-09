package com.engineeringwithspringboot.redis.counter;

import java.math.BigDecimal;

/** Stored as one Redis hash, {@code product:<id>}: each field is a hash field. */
public record Product(String id, String name, BigDecimal price) {
}
