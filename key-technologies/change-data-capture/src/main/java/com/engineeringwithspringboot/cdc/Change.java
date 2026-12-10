package com.engineeringwithspringboot.cdc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One Debezium change event, as the JSON converter writes it to Kafka (schemas off):
 * <pre>{"op":"u", "before":{...}, "after":{...}, "source":{"lsn":29413880, "snapshot":"false", ...}}</pre>
 * {@code op} is c (insert), u (update), d (delete) or r (read by a snapshot). {@code lsn} is where the
 * change sits in Postgres's write-ahead log. A delete is followed by a tombstone (a null value) for log compaction.
 */
public record Change(String op, JsonNode before, JsonNode after, long lsn, String table) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static Change parse(String value) {
        var event = JSON.readTree(value);
        var source = event.path("source");
        return new Change(event.path("op").asString(), nullable(event.path("before")), nullable(event.path("after")),
                source.path("lsn").asLong(), source.path("table").asString());
    }

    private static JsonNode nullable(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node;
    }

    public boolean isDelete() {
        return "d".equals(op);
    }

    /** The row as it is now: the new image, or for a delete the old one. */
    public JsonNode row() {
        return after != null ? after : before;
    }
}
