package com.engineeringwithspringboot.postgres.isolation;

import com.engineeringwithspringboot.postgres.db.SqlStates;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Episode 6b: three two-session scripts. Session A runs at the isolation level under test; session B
 * changes something between A's statements. One thread drives both connections, statement by statement,
 * so the interleaving is exactly the one written here every time.
 */
@Component
public class Anomalies {

    /** What session A read the first and the second time. */
    public record Reads(long first, long second) {
    }

    /** Doctors still on call after both sessions finished, and the SQLSTATE that stopped session B, if any. */
    public record WriteSkew(long onCallAfter, String sessionBError) {
    }

    private final DataSource dataSource;

    Anomalies(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** A reads a balance; B changes it and commits; A reads it again. */
    public Reads nonRepeatableRead(int isolation) throws SQLException {
        try (var a = dataSource.getConnection(); var b = dataSource.getConnection()) {
            reset(b);
            begin(a, isolation);
            long first = single(a, "SELECT balance FROM accounts WHERE id = 1");
            run(b, "UPDATE accounts SET balance = 200 WHERE id = 1");
            long second = single(a, "SELECT balance FROM accounts WHERE id = 1");
            a.commit();
            return new Reads(first, second);
        }
    }

    /** A counts rich accounts; B opens a new rich account and commits; A counts again. */
    public Reads phantomRead(int isolation) throws SQLException {
        try (var a = dataSource.getConnection(); var b = dataSource.getConnection()) {
            reset(b);
            begin(a, isolation);
            long first = single(a, "SELECT count(*) FROM accounts WHERE balance >= 100");
            run(b, "INSERT INTO accounts (id, balance) VALUES (3, 500)");
            long second = single(a, "SELECT count(*) FROM accounts WHERE balance >= 100");
            a.commit();
            return new Reads(first, second);
        }
    }

    /**
     * Rule: at least one doctor on call. Alice and Bob both are. Each checks that someone else is, then goes
     * off call. Neither touches the other's row, so no row lock ever conflicts.
     */
    public WriteSkew writeSkew(int isolation) throws SQLException {
        try (var a = dataSource.getConnection(); var b = dataSource.getConnection(); var check = dataSource.getConnection()) {
            reset(check);
            begin(a, isolation);
            begin(b, isolation);
            String sessionBError = null;
            try {
                if (single(a, "SELECT count(*) FROM on_call WHERE on_call") > 1) {
                    run(a, "UPDATE on_call SET on_call = false WHERE doctor = 'alice'");
                }
                if (single(b, "SELECT count(*) FROM on_call WHERE on_call") > 1) {
                    run(b, "UPDATE on_call SET on_call = false WHERE doctor = 'bob'");
                }
                a.commit();
                b.commit();
            } catch (SQLException e) {
                sessionBError = SqlStates.of(e);
                if (!SqlStates.SERIALIZATION_FAILURE.equals(sessionBError)) throw e;
                b.rollback();
            }
            return new WriteSkew(single(check, "SELECT count(*) FROM on_call WHERE on_call"), sessionBError);
        }
    }

    private static void reset(Connection autocommit) throws SQLException {
        run(autocommit, "TRUNCATE accounts, on_call");
        run(autocommit, "INSERT INTO accounts (id, balance) VALUES (1, 100), (2, 150)");
        run(autocommit, "INSERT INTO on_call (doctor, on_call) VALUES ('alice', true), ('bob', true)");
    }

    private static void begin(Connection connection, int isolation) throws SQLException {
        connection.setAutoCommit(false);
        connection.setTransactionIsolation(isolation);
    }

    private static long single(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void run(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
