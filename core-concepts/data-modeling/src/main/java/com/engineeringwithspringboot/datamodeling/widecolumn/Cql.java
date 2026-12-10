package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import com.datastax.oss.driver.api.core.cql.ResultSet;
import com.datastax.oss.driver.api.core.cql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Episodes 7 and 7b run their CQL through here. {@link #traced} turns on Cassandra's
 * <a href="https://cassandra.apache.org/doc/5.0/cassandra/managing/tools/cqlsh.html#tracing">query tracing</a> for the
 * statements a piece of work runs, so a test can read what each one did: a single-partition query or a scan, and
 * how many rows it read.
 */
@Component
public class Cql {

    /** What some work returned, and the execution of every statement it ran (every page of each). */
    public record Traced<T>(T result, List<ExecutionInfo> executions) {
    }

    private static final int IN_FLIGHT = 128;

    private final CqlSession session;
    private final ThreadLocal<List<ResultSet>> tracing = new ThreadLocal<>();

    public Cql(CqlSession session) {
        this.session = session;
    }

    public ResultSet execute(Statement<?> statement) {
        var traced = tracing.get();
        if (traced == null) return session.execute(statement);
        var rows = session.execute(statement.setTracing(true));
        traced.add(rows);
        return rows;
    }

    /** Writes many statements at once, at most {@value #IN_FLIGHT} in flight. Not traced. */
    public void executeAll(List<? extends Statement<?>> statements) {
        var permits = new Semaphore(IN_FLIGHT);
        var pending = new ArrayList<CompletableFuture<?>>(statements.size());
        for (var statement : statements) {
            permits.acquireUninterruptibly();
            pending.add(session.executeAsync(statement).toCompletableFuture().whenComplete((r, e) -> permits.release()));
        }
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).join();
    }

    public <T> Traced<T> traced(Supplier<T> work) {
        var results = new ArrayList<ResultSet>();
        tracing.set(results);
        try {
            T result = work.get();
            return new Traced<>(result, results.stream().flatMap(r -> r.getExecutionInfos().stream()).toList());
        } finally {
            tracing.remove();
        }
    }
}
