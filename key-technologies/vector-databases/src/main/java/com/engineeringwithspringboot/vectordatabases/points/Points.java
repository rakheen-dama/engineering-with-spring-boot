package com.engineeringwithspringboot.vectordatabases.points;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The synthetic point set (V1__points.sql): its 100 query vectors, and what Postgres reports about its tables. */
@Component
public class Points {

    /**
     * The HNSW search beam (hnsw.ef_search) for queries on points_embedding_hnsw. pgvector's default of 40 left whole
     * queries stranded in the wrong cluster on some index builds (builds aren't deterministic): rebuilding the index 16
     * times, mean recall@10 was 0.940-1.000 at 40 (one build under 0.95, CI hit it on 2026-12-15), 0.979-1.000 at 100,
     * for 960-1,190 pages read instead of 640-910 (the table is 20,000).
     */
    public static final int HNSW_EF_SEARCH = 100;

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
