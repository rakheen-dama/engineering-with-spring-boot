package com.engineeringwithspringboot.vectordatabases.quantize;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/** Episode 9: nearest neighbours through the binary-quantized index, {@code points_embedding_bq}. */
public interface CompactSearch {

    Query nearest(String vector, int k);
}
