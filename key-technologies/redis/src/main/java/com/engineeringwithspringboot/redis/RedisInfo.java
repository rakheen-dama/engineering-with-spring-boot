package com.engineeringwithspringboot.redis;

import io.lettuce.core.api.sync.RedisServerCommands;
import java.util.HashMap;
import java.util.Map;

/**
 * One section of {@code INFO}, parsed. The contracts assert on what Redis itself reports here:
 * {@code commandstats} (calls per command), {@code errorstats} (refusals by error code),
 * {@code stats}, {@code memory}, {@code persistence}, {@code replication}.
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

    public String get(String field) {
        return fields.getOrDefault(field, "");
    }

    public long number(String field) {
        var value = fields.get(field);
        return value == null ? 0 : Long.parseLong(value);
    }

    /** {@code cmdstat_<command>:calls=N,...} from {@code INFO commandstats}; 0 if never called. */
    public long calls(String command) {
        return subField("cmdstat_" + command, "calls");
    }

    /** {@code errorstat_<CODE>:count=N} from {@code INFO errorstats}, e.g. {@code OOM}; 0 if none. */
    public long errors(String code) {
        return subField("errorstat_" + code, "count");
    }

    private long subField(String field, String name) {
        var value = fields.get(field);
        if (value == null) return 0;
        for (var pair : value.split(",")) {
            if (pair.startsWith(name + "=")) return Long.parseLong(pair.substring(name.length() + 1));
        }
        return 0;
    }
}
