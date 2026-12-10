package com.engineeringwithspringboot.cdc.migration;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One md5 per product row (name, price, version), to compare the old and new databases row by row. */
public final class RowHashes {

    private RowHashes() {
    }

    public static Map<Long, String> of(JdbcClient db) {
        var hashes = new HashMap<Long, String>();
        db.sql("SELECT id, md5(row(name, price, version)::text) FROM products")
                .query(rs -> {
                    hashes.put(rs.getLong(1), rs.getString(2));
                });
        return hashes;
    }

    /** Ids that are missing on one side, or whose row differs. */
    public static Set<Long> differences(Map<Long, String> source, Map<Long, String> copy) {
        var ids = new TreeSet<Long>();
        source.forEach((id, hash) -> {
            if (!hash.equals(copy.get(id))) ids.add(id);
        });
        copy.keySet().forEach(id -> {
            if (!source.containsKey(id)) ids.add(id);
        });
        return ids;
    }
}
