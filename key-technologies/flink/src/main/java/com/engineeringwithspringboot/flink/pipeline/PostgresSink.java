package com.engineeringwithspringboot.flink.pipeline;

import java.io.IOException;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import org.apache.flink.api.connector.sink2.Sink;
import org.apache.flink.api.connector.sink2.SinkWriter;
import org.apache.flink.api.connector.sink2.WriterInitContext;

/**
 * Writes each record the moment it arrives: one statement, autocommit. Nothing is tied to Flink's
 * checkpoints, so after a restore Flink replays records the sink has already written (at-least-once).
 * Whether a replay is harmless is decided by the SQL alone.
 */
public record PostgresSink<T>(Database database, String sql, Binder<T> binder) implements Sink<T> {

    @FunctionalInterface
    public interface Binder<T> extends Serializable {
        void bind(PreparedStatement statement, T value) throws SQLException;
    }

    @Override
    public SinkWriter<T> createWriter(WriterInitContext context) throws IOException {
        try {
            var connection = database.open();
            return new Writer<>(connection, connection.prepareStatement(sql), binder);
        } catch (SQLException e) {
            throw new IOException(e);
        }
    }

    private record Writer<T>(Connection connection, PreparedStatement statement, Binder<T> binder)
            implements SinkWriter<T> {

        @Override
        public void write(T value, Context context) throws IOException {
            try {
                binder.bind(statement, value);
                statement.executeUpdate();
            } catch (SQLException e) {
                throw new IOException(e);
            }
        }

        @Override
        public void flush(boolean endOfInput) {
            // every write is already committed
        }

        @Override
        public void close() throws SQLException {
            connection.close();
        }
    }
}
