package com.engineeringwithspringboot.showcase.topk.toptitles.catalogue;

/** What a title id stands for. Both are null if the catalogue doesn't have it: it is counted and shown all the same. */
public record Book(String title, String author) {

    static final Book UNKNOWN = new Book(null, null);
}
