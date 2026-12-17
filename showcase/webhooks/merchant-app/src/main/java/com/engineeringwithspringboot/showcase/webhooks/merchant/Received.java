package com.engineeringwithspringboot.showcase.webhooks.merchant;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The log of every request a hook received, and what it did with it (the verdict). */
@Component
class Received {

    /** @param headers the webhook-* headers as they arrived */
    record Request(long id, String hook, Instant at, String type, String webhookId, Map<String, String> headers,
                   String body, int status, String verdict) {
    }

    private static final TypeReference<Map<String, String>> HEADERS = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Received(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void log(String hook, String type, String webhookId, Map<String, String> headers, String body, int status,
             String verdict) {
        jdbc.sql("""
                INSERT INTO received (hook, type, webhook_id, headers, body, status, verdict)
                VALUES (:hook, :type, :webhook, :headers::jsonb, :body, :status, :verdict)""")
                .param("hook", hook).param("type", type).param("webhook", webhookId)
                .param("headers", json.writeValueAsString(headers))
                .param("body", body.length() > 4096 ? body.substring(0, 4096) : body)
                .param("status", status).param("verdict", verdict)
                .update();
    }

    /** Newest first. */
    List<Request> list(String hook, int limit) {
        return jdbc.sql("SELECT * FROM received WHERE hook = :hook ORDER BY id DESC LIMIT :limit")
                .param("hook", hook).param("limit", limit)
                .query((rs, n) -> new Request(rs.getLong("id"), rs.getString("hook"),
                        rs.getTimestamp("at").toInstant(), rs.getString("type"), rs.getString("webhook_id"),
                        json.readValue(rs.getString("headers"), HEADERS), rs.getString("body"), rs.getInt("status"),
                        rs.getString("verdict")))
                .list();
    }

    void clear(String hook) {
        jdbc.sql("DELETE FROM received WHERE hook = :hook").param("hook", hook).update();
    }
}
