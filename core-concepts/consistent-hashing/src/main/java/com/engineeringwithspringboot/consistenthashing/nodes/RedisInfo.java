package com.engineeringwithspringboot.consistenthashing.nodes;

import io.lettuce.core.api.sync.RedisServerCommands;
import java.util.HashMap;
import java.util.Map;

/**
 * One section of {@code INFO}, parsed. The contracts assert on what each node reports: {@code stats}
 * ({@code keyspace_hits}, {@code keyspace_misses}) and {@code commandstats} (calls per command).
 */
public record RedisInfo(Map<String, String> fields) {

    public static RedisInfo read(RedisServerCommands<String, String> redis, String section) {
        var fields = new HashMap<String, String>();
        for (var line : redis.info(section).split("\r?\n")) {
            int colon = line.indexOf(':');
            if (line.isBlank() || line.startsWith("#") || colon < 0) continue;
            fields.put(line.substring(0, colon), line.substring(colon + 1));
        }
        return new RedisInfo(fields);
    }

    public long number(String field) {
        var value = fields.get(field);
        return value == null ? 0 : Long.parseLong(value);
    }

    /** {@code cmdstat_<command>:calls=N,...}; 0 if the command was never called. */
    public long calls(String command) {
        var value = fields.get("cmdstat_" + command);
        if (value == null) return 0;
        for (var pair : value.split(",")) {
            if (pair.startsWith("calls=")) return Long.parseLong(pair.substring("calls=".length()));
        }
        return 0;
    }
}
