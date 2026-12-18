package com.engineeringwithspringboot.showcase.scalingreads.app.catalogue;

import java.math.BigDecimal;

/** A product as a list shows it: everything in it comes from one row of {@code product_summaries}. */
public record ListRow(long id, String name, BigDecimal price, String category, BigDecimal rating, int reviews, long version) {
}
