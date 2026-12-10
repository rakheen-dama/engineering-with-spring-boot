package com.engineeringwithspringboot.vectordatabases.qdrant;

/** Episode 10: episode 5's question, "the k nearest points this seller sells", asked of Qdrant. */
public interface SellerSearch {

    String collection();

    /** Whether the collection gets a payload index on {@code seller}. */
    boolean indexSeller();
}
