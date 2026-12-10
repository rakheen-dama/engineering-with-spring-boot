package com.engineeringwithspringboot.cdc.search;

import java.math.BigDecimal;

/** A product as the search copy stores it. {@code version} is the Postgres row's version. */
public record ProductDoc(String name, BigDecimal price, long version) {
}
