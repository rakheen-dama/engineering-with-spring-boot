package com.engineeringwithspringboot.cassandra.support;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.AsyncResultSet;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.cql.ResultSet;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.datastax.oss.driver.api.core.cql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Every episode runs its CQL through here. {@link #traced} turns on Cassandra's
 * <a href="https://cassandra.apache.org/doc/5.0/cassandra/managing/tools/cqlsh.html#tracing">query tracing</a> for
 * the statements a piece of work runs, and keeps each statement's {@link ExecutionInfo} (coordinator, warnings),
 * so a test can read what Cassandra did: which nodes, how many rows and tombstones, a read repair.
 */
@Component
public class Cql {

    /** What some work returned, and the execution of every statement it ran (every page of each). */
    public record Traced<T>(T result, List<ExecutionInfo> executions) {
    }

    private static final int IN_FLIGHT = 128;

    private final CqlSession session;
    // Inside traced(): how to get each traced request's executions once the work is done. A result set gains one
    // execution per page as the work reads on, so they are collected at the end, not when the statement runs.
    private final ThreadLocal<List<Supplier<List<ExecutionInfo>>>> tracing = new ThreadLocal<>();

    public Cql(CqlSession session, CassandraSchema schema) {
        this.session = session;
    }

    /** Prepared once per query text: the driver caches it, and token-aware routing needs the bound key. */
    public PreparedStatement prepare(String cql) {
        return session.prepare(cql);
    }

    public CqlSession session() {
        return session;
    }

    public ResultSet execute(Statement<?> statement) {
        var traced = tracing.get();
        if (traced == null) return session.execute(statement);
        var rows = session.execute(statement.setTracing(true));
        traced.add(rows::getExecutionInfos);
        return rows;
    }

    public ResultSet execute(String cql, Object... values) {
        return execute(SimpleStatement.newInstance(cql, values));
    }

    /**
     * Runs many statements at once, at most {@value #IN_FLIGHT} in flight, and returns each one's execution, in
     * the order of {@code statements}. Traced like {@link #execute} inside {@link #traced}.
     */
    public List<ExecutionInfo> executeAll(List<? extends Statement<?>> statements) {
        var trace = tracing.get() != null;
        var permits = new Semaphore(IN_FLIGHT);
        var pending = new ArrayList<CompletableFuture<AsyncResultSet>>(statements.size());
        for (var statement : statements) {
            permits.acquireUninterruptibly();
            pending.add(session.executeAsync(trace ? statement.setTracing(true) : statement).toCompletableFuture()
                    .whenComplete((rows, error) -> permits.release()));
        }
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).join();
        var executions = pending.stream().map(f -> f.join().getExecutionInfo()).toList();
        if (trace) tracing.get().add(() -> executions);
        return executions;
    }

    public <T> Traced<T> traced(Supplier<T> work) {
        var executions = new ArrayList<Supplier<List<ExecutionInfo>>>();
        tracing.set(executions);
        try {
            T result = work.get();
            return new Traced<>(result, executions.stream().flatMap(e -> e.get().stream()).toList());
        } finally {
            tracing.remove();
        }
    }
}
