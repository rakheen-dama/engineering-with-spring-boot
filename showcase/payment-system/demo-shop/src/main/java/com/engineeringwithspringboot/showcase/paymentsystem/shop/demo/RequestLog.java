package com.engineeringwithspringboot.showcase.paymentsystem.shop.demo;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Everything this server was sent, so that anyone can check that no card number was among it. */
@Repository
public class RequestLog {

    public record Received(Instant at, String method, String path, Map<String, String> headers, String body) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    RequestLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Postgres can't store a NUL character; its place is marked. */
    public void add(Received request) {
        jdbc.sql("INSERT INTO requests (at, method, path, headers, body) VALUES (?, ?, ?, ?, ?)")
                .params(request.at().atOffset(ZoneOffset.UTC), request.method(), request.path(),
                        json.writeValueAsString(request.headers()), request.body().replace('\0', '\uFFFD'))
                .update();
    }

    List<Received> latest(int limit, Instant since) {
        return jdbc.sql("""
                SELECT at, method, path, headers, body FROM requests WHERE at >= ? ORDER BY at DESC, id DESC LIMIT ?""")
                .params(since.atOffset(ZoneOffset.UTC), limit)
                .query((row, number) -> new Received(row.getTimestamp("at").toInstant(), row.getString("method"),
                        row.getString("path"), json.readValue(row.getString("headers"), new TypeReference<>() { }),
                        row.getString("body")))
                .list();
    }
}
