package com.engineeringwithspringboot.cdc.profiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.Faults;
import com.engineeringwithspringboot.cdc.Pipeline;
import com.engineeringwithspringboot.cdc.ShopConnector;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7. After a rename returns, the next read shows the new name (read-your-writes); and no read keeps
 * showing the old name for long. The CDC invalidator is held before it deletes the key (a test-only seam), so
 * the gap a real pipeline leaves (connector, topic, consumer) is visible every run, not just most runs.
 */
@CdcIntegrationTest
public abstract class ProfileCacheContract {

    @Autowired Map<String, ProfileCache> strategies;
    @Autowired Profiles profiles;
    @Autowired Faults faults;
    @Autowired Pipeline pipeline;

    protected abstract String strategy();

    ProfileCache cache() {
        return strategies.get(strategy());
    }

    @AfterEach
    void disarm() {
        faults.reset();
    }

    @Test
    void theWriterReadsItsOwnRename() {
        long wal = pipeline.walPosition();
        long ada = profiles.create("Ada");
        // The CDC invalidator has handled the insert, so the hold below catches the rename's change.
        pipeline.awaitApplied(wal, "profiles-cdc-invalidate", ShopConnector.topic("profiles"));
        assertThat(cache().displayName(ada)).isEqualTo("Ada");    // cached now

        var hold = faults.holdInvalidation(ada);
        try {
            cache().rename(ada, "Ada Lovelace");
            assertThat(cache().displayName(ada)).as("profile %d read right after its rename returned", ada)
                    .isEqualTo("Ada Lovelace");
        } finally {
            hold.release();
        }
    }

    @Test
    void anOldNameDoesNotLingerInTheCache() {
        long grace = profiles.create("Grace");
        assertThat(cache().displayName(grace)).isEqualTo("Grace");

        cache().rename(grace, "Grace Hopper");

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(cache().displayName(grace)).isEqualTo("Grace Hopper"));
    }
}
