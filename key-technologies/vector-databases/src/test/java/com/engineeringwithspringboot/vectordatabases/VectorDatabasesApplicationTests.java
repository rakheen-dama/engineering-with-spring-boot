package com.engineeringwithspringboot.vectordatabases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.vectordatabases.embed.MiniLm;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@VectorIntegrationTest
class VectorDatabasesApplicationTests {

    @Autowired JdbcClient jdbc;
    @Autowired MiniLm miniLm;
    @Autowired TransactionTemplate tx;

    @Test
    void connectsToTheSameVersionsAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.");
        assertThat(jdbc.sql("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
                .query(String.class).single()).isEqualTo("1.0.0");
        // The 1.0 defaults the episodes are about. pgvector registers its settings when a session first loads it.
        tx.executeWithoutResult(status -> {
            jdbc.sql("SELECT '[1]'::vector").query(String.class).single();
            assertThat(jdbc.sql("SHOW hnsw.iterative_scan").query(String.class).single()).isEqualTo("strict_order");
            assertThat(jdbc.sql("SHOW ivfflat.probes").query(String.class).single()).isEqualTo("-1");
        });
        assertThat(jdbc.sql("SHOW maintenance_work_mem").query(String.class).single()).isEqualTo("512MB");
    }

    @Test
    void generatesTheSameUnitVectorsEveryTime() {
        assertThat(jdbc.sql("SELECT count(*) FROM points").query(Long.class).single()).isEqualTo(100_000);
        assertThat(jdbc.sql("SELECT min(vector_norm(embedding)), max(vector_norm(embedding)) FROM points")
                .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)}).single())
                .containsExactly(new double[] {1, 1}, within(1e-5));
        assertThat(jdbc.sql("SELECT count(DISTINCT cluster) FROM point_queries").query(Long.class).single())
                .isEqualTo(100);
    }

    @Test
    void embedsTextInProcess() {
        var cat = miniLm.embed("The cat sat on the mat");
        var feline = miniLm.embed("A feline rested on a rug");
        var stocks = miniLm.embed("The stock market crashed");

        assertThat(cat).hasSize(384);
        assertThat(norm(cat)).isCloseTo(1.0, within(1e-4));
        assertThat(cosine(cat, feline)).isGreaterThan(cosine(cat, stocks) + 0.3);
    }

    static double norm(float[] v) {
        double s = 0;
        for (float x : v) s += x * x;
        return Math.sqrt(s);
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) dot += a[i] * b[i];
        return dot / (norm(a) * norm(b));
    }
}
