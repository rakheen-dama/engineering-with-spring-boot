package com.engineeringwithspringboot.vectordatabases.points;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The synthetic point set (V1__points.sql): its 100 query vectors, and what Postgres reports about its tables. */
@Component
public class Points {

    /** A query vector in pgvector's text form, and the cluster it was drawn from. */
    public record QueryPoint(int qid, int cluster, String vector) {
    }

    private final JdbcClient jdbc;

    public Points(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<QueryPoint> queries() {
        return jdbc.sql("SELECT qid, cluster, q::text AS vector FROM point_queries ORDER BY qid")
                .query(QueryPoint.class).list();
    }

    public QueryPoint query(int qid) {
        return jdbc.sql("SELECT qid, cluster, q::text AS vector FROM point_queries WHERE qid = ?")
                .param(qid).query(QueryPoint.class).single();
    }

    /** 8 KB pages the table's rows take: what reading all of it costs. */
    public long pages(String table) {
        return jdbc.sql("SELECT pg_relation_size(?::regclass) / 8192").param(table).query(Long.class).single();
    }

    /** Bytes an index takes on disk (and in shared buffers, to be fast). */
    public long bytes(String relation) {
        return jdbc.sql("SELECT pg_relation_size(?::regclass)").param(relation).query(Long.class).single();
    }
}
