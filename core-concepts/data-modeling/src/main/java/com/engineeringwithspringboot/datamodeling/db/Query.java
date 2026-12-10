package com.engineeringwithspringboot.datamodeling.db;

import java.util.List;

/** One SQL statement and its parameters: the app runs it, a test asks Postgres how it ran it. */
public record Query(String sql, List<Object> params) {

    public static Query of(String sql, Object... params) {
        return new Query(sql, List.of(params));
    }
}
