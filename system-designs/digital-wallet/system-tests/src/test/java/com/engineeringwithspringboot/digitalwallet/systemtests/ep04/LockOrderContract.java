package com.engineeringwithspringboot.digitalwallet.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Http;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: A pays B while B pays A. Both transfers hold their first lock at the same moment (the gate), then ask
 * for the second. Both must complete: no transfer may be the deadlock victim Postgres aborts (40P01, reported back
 * as a 503).
 */
abstract class LockOrderContract extends SystemTest {

    @Test
    void opposingTransfersBothComplete() {
        var a = api.openAccount("a");
        var b = api.openAccount("b");
        api.fund(a, 5_000);
        api.fund(b, 5_000);

        seams.gate("AFTER_FIRST_LOCK", 2, Duration.ofSeconds(1));
        var responses = Concurrently.run(2, i -> i == 0 ? api.transfer(a, b, 1_000) : api.transfer(b, a, 1_000));

        assertThat(responses).as("SQL states: %s", responses.stream().map(Http.Response::sqlState).toList())
                .allMatch(r -> r.status() == 201);
        assertThat(api.balance(a)).isEqualTo(5_000);
        assertThat(api.balance(b)).isEqualTo(5_000);
        books.assertLedgerAddsUp();
    }
}
