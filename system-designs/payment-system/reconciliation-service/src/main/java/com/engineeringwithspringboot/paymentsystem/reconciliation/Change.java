package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * One Debezium change event (JSON, no schemas): which table, what operation, the row after it (or before, for a
 * delete), and the WAL position ({@code source.lsn}) that orders it among all of the database's changes.
 */
public record Change(String table, String op, JsonNode before, JsonNode after, long lsn, Instant committedAt) {

    static Change of(JsonNode event) {
        var source = event.path("source");
        return new Change(source.path("table").asString(), event.path("op").asString(),
                nullable(event.path("before")), nullable(event.path("after")), source.path("lsn").asLong(),
                Instant.ofEpochMilli(source.path("ts_ms").asLong()));
    }

    /** The row as it is after the change; for a delete, as it was. */
    public JsonNode row() {
        return after != null ? after : before;
    }

    public String text(String field) {
        var value = row().path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    public String previous(String field) {
        if (before == null) {
            return null;
        }
        var value = before.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static JsonNode nullable(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node;
    }
}
