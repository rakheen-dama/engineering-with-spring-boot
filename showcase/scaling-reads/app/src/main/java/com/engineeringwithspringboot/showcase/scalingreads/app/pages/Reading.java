package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

/**
 * A product's page and where this reader got it from.
 *
 * @param copy       which of the copies was asked; 0: none, Redis is away
 * @param found      what was in that copy
 * @param by         for {@link From#WAITED}: whose rebuild it was
 * @param queries    statements at Postgres for this reader: 1 if it rebuilt the page, else 0
 * @param stored     for {@link From#REBUILT}: what became of the new page
 * @param newest     the version the cache knows of: the page's own, or the newer one that kept it from being stored
 */
public record Reading(ProductPage page, From from, int copy, Found found, By by, int queries, Stored stored,
                      long newest) {

    public enum From { CACHE, WAITED, REBUILT }

    public enum Found { PAGE, MARK, NOTHING, REDIS_AWAY }

    public enum By { NOBODY, ANOTHER_READER, ANOTHER_INSTANCE }

    public enum Stored { NOT_NEEDED, IN_EVERY_COPY, NEWER_VERSION_EXISTS, REDIS_AWAY, TOOK_TOO_LONG }
}
