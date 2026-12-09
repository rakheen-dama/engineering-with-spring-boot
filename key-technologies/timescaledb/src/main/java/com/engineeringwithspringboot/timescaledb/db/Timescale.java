package com.engineeringwithspringboot.timescaledb.db;

import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What TimescaleDB reports about a hypertable: its chunks, its size, and how its columnstore batched the rows.
 * The public views ({@code timescaledb_information.*}) and size functions come first; the batch counts only exist
 * in {@code _timescaledb_catalog}, the extension's own catalog.
 */
@Component
public class Timescale {

    /** Rows in and batches out of the columnstore conversion. One batch is one row of the compressed chunk. */
    public record Batches(long rows, long batches) {

        public double rowsPerBatch() {
            return batches == 0 ? 0 : (double) rows / batches;
        }
    }

    private final JdbcClient jdbc;

    Timescale(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The chunks of a hypertable, or of a continuous aggregate's materialization hypertable when given the
     * aggregate's view name.
     */
    public Set<String> chunks(String name) {
        return new LinkedHashSet<>(jdbc.sql("""
                        SELECT chunk_name FROM timescaledb_information.chunks
                        WHERE hypertable_name = coalesce((SELECT materialization_hypertable_name
                                                          FROM timescaledb_information.continuous_aggregates
                                                          WHERE view_name = :name), :name)
                        ORDER BY range_start
                        """)
                .param("name", name).query(String.class).list());
    }

    /**
     * The compressed twins of the hypertable's columnstore chunks, one row per batch. In 2.32 the twin of
     * {@code _hyper_1_2_chunk} is the table {@code _timescaledb_internal._hyper_1_2_chunk_compressed}.
     */
    public Set<String> compressedChunks(String hypertable) {
        return new LinkedHashSet<>(jdbc.sql("""
                        SELECT c.relname
                        FROM timescaledb_information.chunks ch
                        JOIN pg_class c ON c.relname = ch.chunk_name || '_compressed'
                        JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = ch.chunk_schema
                        WHERE ch.hypertable_name = ? AND ch.is_compressed
                        ORDER BY ch.range_start
                        """)
                .param(hypertable).query(String.class).list());
    }

    /** Bytes on disk: every chunk, compressed or not, with its indexes and TOAST. */
    public long size(String hypertable) {
        return jdbc.sql("SELECT hypertable_size(?::regclass)").param(hypertable).query(Long.class).single();
    }

    public Batches batches(String hypertable) {
        return jdbc.sql("""
                        SELECT coalesce(sum(s.numrows_pre_compression), 0) AS rows,
                               coalesce(sum(s.numrows_post_compression), 0) AS batches
                        FROM _timescaledb_catalog.compression_chunk_size s
                        JOIN _timescaledb_catalog.chunk c ON c.id = s.chunk_id
                        JOIN _timescaledb_catalog.hypertable h ON h.id = c.hypertable_id
                        WHERE h.table_name = ?
                        """)
                .param(hypertable).query(Batches.class).single();
    }

    public long rows(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    /** Bytes of WAL written so far by the whole server. */
    public long walPosition() {
        return jdbc.sql("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')::bigint").query(Long.class).single();
    }
}
