package com.engineeringwithspringboot.vectordatabases.search;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/** Episode 1: find catalogue items for what a shopper typed. Rows carry id, kind, code and name. */
public interface CatalogSearch {

    Query search(String text, int k);
}
