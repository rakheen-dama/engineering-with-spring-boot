package com.engineeringwithspringboot.vectordatabases.models;

import com.engineeringwithspringboot.vectordatabases.db.Query;

/**
 * Episode 8: move the catalogue from all-MiniLM-L6-v2 to bge-small-en-v1.5 while shoppers keep searching. The backfill
 * re-embeds items in id order, which is kind by kind; then the reader cuts over to the new model.
 */
public interface ModelMigration {

    /** Back to the start: every item embedded with the old model, the reader on the old model. */
    void reset();

    /** Re-embed the first {@code fraction} of the items (by id) with the new model. */
    void backfill(double fraction);

    /** Start embedding queries with the new model. */
    void cutOver();

    Query search(String text, int k);
}
