package com.engineeringwithspringboot.digitalwallet.systemtests.ep04b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Http;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 4b: ten payers pay one payee at once, every transaction started before any commits (the gate holds each
 * after its first statement). Locking queues them on the payee's row; every one of them must then go through, as
 * the source says pessimistic locking does, without a serialization failure (40001) for the client to retry.
 */
abstract class IsolationContract extends SystemTest {

    @Test
    void concurrentTransfersIntoOneAccountAllComplete() {
        var payee = api.openAccount("payee");
        var payers = new String[10];
        for (int i = 0; i < payers.length; i++) {
            payers[i] = api.openAccount("payer");
            api.fund(payers[i], 1_000);
        }

        seams.gate("AFTER_FIRST_STATEMENT", payers.length, Duration.ofSeconds(2));
        var responses = Concurrently.run(payers.length, i -> api.transfer(payers[i], payee, 500));

        assertThat(responses).as("SQL states: %s", responses.stream().map(Http.Response::sqlState).toList())
                .allMatch(r -> r.status() == 201);
        assertThat(api.balance(payee)).isEqualTo(5_000);
        books.assertLedgerAddsUp();
    }
}
