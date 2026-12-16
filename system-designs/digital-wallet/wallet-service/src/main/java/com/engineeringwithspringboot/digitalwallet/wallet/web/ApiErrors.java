package com.engineeringwithspringboot.digitalwallet.wallet.web;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;

/**
 * Errors as {@code {"error": {"type", "message", "sqlState"}}}. Postgres refusing to go on (a serialization failure,
 * a deadlock victim, a lock wait past {@code lock_timeout}) is a 503 the client may retry; the SQL state says which
 * (the contracts count them). Anything else from the database is a 500 with its SQL state. The database's own message
 * (table, constraint and key names, values) goes to the log, never to the client.
 */
@RestControllerAdvice
public class ApiErrors {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    /** 40001 serialization failure, 40P01 deadlock detected, 55P03 lock not available. */
    private static final java.util.Set<String> RETRYABLE = java.util.Set.of("40001", "40P01", "55P03");

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e) {
        return error(e.status(), e.type(), e.getMessage(), null);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> database(DataAccessException e) {
        var state = sqlState(e);
        if (state != null && RETRYABLE.contains(state)) {
            log.info("refused by the database ({}): {}", state, e.getMostSpecificCause().getMessage());
            return error(HttpStatus.SERVICE_UNAVAILABLE, "retry", "the database refused the transaction; try again", state);
        }
        log.error("database error ({})", state, e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "database_error", "the database failed the request", state);
    }

    /**
     * No connection free within Hikari's {@code connection-timeout}: every connection is held by a transaction (in
     * episode 4's deadlock sweep, waiting on locks). Not a DataAccessException, so it needs its own handler.
     */
    @ExceptionHandler(CannotCreateTransactionException.class)
    ResponseEntity<Map<String, Object>> noConnection(CannotCreateTransactionException e) {
        log.warn("no database connection: {}", e.getMostSpecificCause().getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE, "database_busy", "no database connection was free; try again", null);
    }

    /** A call to another service failed (episode 6's inline notification): the transfer was rolled back. */
    @ExceptionHandler(RestClientException.class)
    ResponseEntity<Map<String, Object>> downstream(RestClientException e) {
        log.warn("call to another service failed", e);
        return error(HttpStatus.SERVICE_UNAVAILABLE, "downstream_unavailable", "a service this one depends on did not answer", null);
    }

    public static String sqlState(Throwable e) {
        for (var t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message, String sqlState) {
        var body = new LinkedHashMap<String, Object>();
        body.put("type", type);
        body.put("message", message == null ? "" : message);
        if (sqlState != null) {
            body.put("sqlState", sqlState);
        }
        return ResponseEntity.status(status).body(Map.of("error", body));
    }
}
