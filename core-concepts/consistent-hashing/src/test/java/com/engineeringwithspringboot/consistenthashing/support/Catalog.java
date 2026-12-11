package com.engineeringwithspringboot.consistenthashing.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** The cached data: product pages {@code product:0} .. {@code product:N-1}. {@link #load} stands in for the database. */
public final class Catalog {

    public static final int KEYS = 20_000;

    private Catalog() {
    }

    public static List<String> keys() {
        return IntStream.range(0, KEYS).mapToObj(i -> "product:" + i).toList();
    }

    public static Map<String, String> entries() {
        var entries = new LinkedHashMap<String, String>();
        for (var key : keys()) entries.put(key, load(key));
        return entries;
    }

    public static String load(String key) {
        return "page of " + key;
    }

    public static List<String> members(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "node-" + i).toList();
    }
}
