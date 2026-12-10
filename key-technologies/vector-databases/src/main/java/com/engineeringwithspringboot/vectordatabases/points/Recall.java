package com.engineeringwithspringboot.vectordatabases.points;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Recall@k: of the k true nearest neighbours, the fraction a search returned. The truth is Postgres's own exact
 * answer: the same query with index scans switched off, so it compares the query with every row.
 */
@Component
public class Recall {

    /**
     * @param mean     average over the queries
     * @param worst    the lowest single query's recall
     * @param returned average number of rows returned (an index can return fewer than k)
     */
    public record Result(double mean, double worst, double returned) {
    }

    private final Explain explain;

    public Recall(Explain explain) {
        this.explain = explain;
    }

    /** {@code search} turns a query vector into a query returning {@code id}s; it is also run exactly, as the truth. */
    public Result of(List<Points.QueryPoint> queries, int k, Function<Points.QueryPoint, Query> search) {
        return of(queries, k, search, search);
    }

    public Result of(List<Points.QueryPoint> queries, int k, Function<Points.QueryPoint, Query> search,
                     Function<Points.QueryPoint, Query> truth) {
        double sum = 0, worst = 1, returned = 0;
        for (var q : queries) {
            var exact = new HashSet<>(explain.ids(exact(truth.apply(q))));
            var found = explain.ids(search.apply(q));
            double r = exact.isEmpty() ? 1 : found.stream().filter(exact::contains).count() / (double) Math.min(k, exact.size());
            sum += r;
            worst = Math.min(worst, r);
            returned += found.size();
        }
        return new Result(sum / queries.size(), worst, returned / queries.size());
    }

    /**
     * The same query, with no index able to answer it: a sequential scan and a sort, so the true answer.
     * <p>
     * Its own SQL text, and a fresh plan every time: after five executions the JDBC driver switches to a server-side
     * prepared statement, and Postgres may keep a cached plan that was made before {@code enable_indexscan} was
     * switched off.
     */
    public static Query exact(Query query) {
        return new Query("/* exact */ " + query.sql(), query.params(), query.settings())
                .with("plan_cache_mode", "force_custom_plan")
                .with("enable_indexscan", "off").with("enable_bitmapscan", "off");
    }
}
