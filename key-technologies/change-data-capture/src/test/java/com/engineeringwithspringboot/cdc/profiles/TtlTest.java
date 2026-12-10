package com.engineeringwithspringboot.cdc.profiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Episode 7's trade-off, stated as tests rather than run against the read-your-writes contract it gives up:
 * a rename is invisible until the entry expires, then visible to everyone. Bounded staleness, no machinery.
 */
@CdcIntegrationTest
class TtlTest {

    @Autowired @Qualifier("ttl") ProfileCache cache;
    @Autowired Profiles profiles;

    @Test
    void aRenameShowsUpWithinOneTtl() {
        long ada = profiles.create("Ada");
        assertThat(cache.displayName(ada)).isEqualTo("Ada");

        cache.rename(ada, "Ada Lovelace");

        assertThat(cache.displayName(ada)).as("right after the rename: the cached entry is still served").isEqualTo("Ada");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->   // cdc.cache-ttl = 5s
                assertThat(cache.displayName(ada)).isEqualTo("Ada Lovelace"));
    }
}
