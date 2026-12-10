package com.engineeringwithspringboot.vectordatabases.shape;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 3: three ways to write "the 10 most similar points" against {@code points}, whose HNSW index was built for
 * cosine distance ({@code vector_cosine_ops}). On unit vectors all three return the same rows; only one can use the
 * index.
 */
public interface QueryShape {

    Query nearest(String vector, int k);
}
