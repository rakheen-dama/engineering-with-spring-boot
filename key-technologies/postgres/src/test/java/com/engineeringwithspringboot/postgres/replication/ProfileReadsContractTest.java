package com.engineeringwithspringboot.postgres.replication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.postgres.Replica;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Its own primary + standby. Replay on the standby is paused with {@code pg_wal_replay_pause()}: the lag is
 * there on every run, not just under load. The standby still receives and flushes the WAL.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ProfileReadsContractTest {

    ReplicatedPostgres pair;
    Replica replica;
    ProfileReads profiles;

    protected abstract ProfileReads strategy(PrimaryWrites writes, JdbcClient primary, Replica replica);

    @BeforeAll
    void startPair() {
        pair = new ReplicatedPostgres().start();
        replica = new Replica(pair.replicaProperties());
        profiles = strategy(new PrimaryWrites(pair.primary()), pair.primary(), replica);
        profiles.updateBio(1, "old bio");
        pair.awaitReplayed();
    }

    @AfterEach
    void resume() {
        pair.resumeReplay();
    }

    @AfterAll
    void stopPair() {
        if (replica != null) replica.close();
        if (pair != null) pair.close();
    }

    @Test
    void aUserSeesTheBioTheyJustSaved() {
        pair.pauseReplay();
        var token = profiles.updateBio(1, "new bio");
        var replayed = pair.replayedLsn();

        var profile = profiles.read(1, token);

        assertThat(pair.replica().sql("SELECT ?::pg_lsn < ?::pg_lsn").params(replayed, token).query(Boolean.class).single())
                .as("the standby is behind: replayed %s, write at %s", replayed, token).isTrue();
        assertThat(profile.bio()).as("bio read back (from the %s; standby replayed up to %s, the write is at %s)",
                profile.fromReplica() ? "standby" : "primary", replayed, token).isEqualTo("new bio");
    }

    @Test
    void readsGoToTheStandbyOnceItHasCaughtUp() {
        var token = profiles.updateBio(1, "caught up");
        pair.awaitReplayed();

        await().untilAsserted(() -> assertThat(profiles.read(1, token)).isEqualTo(new ProfileReads.Profile("caught up", true)));
    }
}
