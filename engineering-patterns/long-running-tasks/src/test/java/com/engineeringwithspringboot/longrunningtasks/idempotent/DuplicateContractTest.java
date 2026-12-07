package com.engineeringwithspringboot.longrunningtasks.idempotent;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.Race;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Episode 5. An impatient user clicks "Export" three times. The browser sends the same
 * {@code Idempotency-Key} with each click, and the three requests arrive at the same instant.
 * One action must make one job, one render and one notification, and all three clicks must
 * get the same job id back.
 */
public abstract class DuplicateContractTest extends ExportContractSupport {

    @Test
    void threeClicksWithOneKey_makeOneJob() throws Exception {
        long account = newAccount();
        String key = "export-click-" + account;

        var outcomes = Race.run(3, i -> strategy().submit(ExportRequest.of(account, 4), key));

        assertThat(Race.failures(outcomes)).as("clicks that failed").isZero();
        var ids = Race.values(outcomes).stream().map(Submission::jobId).distinct().toList();
        boolean settled = settles(account, Duration.ofSeconds(15));

        var soft = new SoftAssertions();
        soft.assertThat(settled).as("every job of the account finished").isTrue();
        soft.assertThat(ids).as("distinct job ids handed back to the three clicks").hasSize(1);
        soft.assertThat(jobsOf(account)).as("jobs saved").hasSize(1);
        soft.assertThat(renders(account)).as("renders started").isEqualTo(1);
        soft.assertThat(notifications(account)).as("'export ready' notifications").isEqualTo(1);
        soft.assertAll();
    }
}
