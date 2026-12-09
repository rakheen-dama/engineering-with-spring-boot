package com.engineeringwithspringboot.postgres.replication;

import com.engineeringwithspringboot.postgres.Replica;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Every read goes to the replica. Replication is asynchronous as far as reads are concerned: the replica
 * applies the primary's WAL a little later (replay lag). Read straight after a write, and the replica may not
 * have applied it yet: the user sees their old bio.
 */
@Component("replica-reads")
class ReplicaReads implements ProfileReads {

    private final PrimaryWrites writes;
    private final JdbcClient replica;

    ReplicaReads(PrimaryWrites writes, Replica replica) {
        this.writes = writes;
        this.replica = replica.jdbc();
    }

    @Override
    public String updateBio(long userId, String bio) {
        return writes.updateBio(userId, bio);
    }

    @Override
    public Profile read(long userId, String token) {
        return replica.sql("SELECT bio, pg_is_in_recovery() AS from_replica FROM profiles WHERE user_id = ?").param(userId)
                .query(Profile.class).optional().orElse(new Profile(null, true));
    }
}
