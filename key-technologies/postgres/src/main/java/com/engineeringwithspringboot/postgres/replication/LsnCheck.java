package com.engineeringwithspringboot.postgres.replication;

import com.engineeringwithspringboot.postgres.Replica;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Read your own writes. Ask the replica how far it has replayed ({@code pg_last_wal_replay_lsn()}); if that is
 * at or past this client's last write, the replica has it. Otherwise read this one from the primary. Clients
 * that have not written recently still read from the replica.
 */
@Component("lsn-check")
class LsnCheck implements ProfileReads {

    private static final String SELECT = "SELECT bio, pg_is_in_recovery() AS from_replica FROM profiles WHERE user_id = ?";

    private final PrimaryWrites writes;
    private final JdbcClient primary;
    private final JdbcClient replica;

    LsnCheck(PrimaryWrites writes, JdbcClient primary, Replica replica) {
        this.writes = writes;
        this.primary = primary;
        this.replica = replica.jdbc();
    }

    @Override
    public String updateBio(long userId, String bio) {
        return writes.updateBio(userId, bio);
    }

    @Override
    public Profile read(long userId, String token) {
        boolean caughtUp = token == null || replica.sql("SELECT pg_last_wal_replay_lsn() >= ?::pg_lsn")
                .param(token).query(Boolean.class).single();
        var source = caughtUp ? replica : primary;
        return source.sql(SELECT).param(userId).query(Profile.class).optional().orElse(new Profile(null, !caughtUp));
    }
}
