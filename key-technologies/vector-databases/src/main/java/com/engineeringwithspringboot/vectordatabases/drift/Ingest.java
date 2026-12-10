package com.engineeringwithspringboot.vectordatabases.drift;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 7: a catalogue that keeps growing. It starts with clusters 0-89 (90,000 points) and an IVF index trained on
 * them; then clusters 90-99 arrive: 10,000 points of kinds the index has never seen, like a new product line.
 */
public interface Ingest {

    int NEW_CLUSTERS_FROM = 90;
    /** rows / 1000 for the starting 90,000. */
    int LISTS = 90;

    /** Load the starting catalogue and build its index. */
    void reset();

    /** The new arrivals: clusters 90-99. */
    void addNewArrivals();

    /** The periodic rebuild that folds everything into one well-trained index. */
    void compact();

    Query nearest(String vector, int k);
}
