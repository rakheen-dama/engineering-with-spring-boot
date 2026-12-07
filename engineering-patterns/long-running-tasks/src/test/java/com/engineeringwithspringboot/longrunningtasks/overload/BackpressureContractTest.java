package com.engineeringwithspringboot.longrunningtasks.overload;

import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Episode 6. During the burst, the queue must keep working: Redis never refuses a command for
 * lack of memory, every job we accepted runs once the workers recover, and a job we cannot
 * take is refused cleanly (503), never with an error.
 */
public abstract class BackpressureContractTest extends OverloadSupport {

    @Test
    void aBurstWhileWorkersStall_neverFillsRedis_andEveryAcceptedJobRuns() throws Exception {
        var result = burst(Duration.ofSeconds(30));
        System.out.printf("[%s] accepted %d, refused %d, errors %d, most waiting %d, Redis OOM refusals %d%n",
                strategyKey(), result.accepted().size(), result.rejected(), result.errors().size(),
                result.maxWaiting(), result.oomErrors());

        var soft = new SoftAssertions();
        soft.assertThat(result.errors()).as("submissions that failed with an error instead of a 202 or a 503").isEmpty();
        soft.assertThat(result.oomErrors()).as("commands Redis refused because it was out of memory").isZero();
        soft.assertThat(result.drained())
                .as("every accepted job completed before the 30 s deadline").isTrue();
        soft.assertThat(completed(result.account()))
                .as("accepted jobs completed within 30 s of the workers recovering (accepted: %d)", result.accepted().size())
                .isEqualTo(result.accepted().size());
        soft.assertAll();
    }
}
