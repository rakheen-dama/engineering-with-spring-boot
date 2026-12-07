package com.engineeringwithspringboot.longrunningtasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.longrunningtasks.demo.FailureInjector;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.ExportStrategy;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.export.JobStore;
import com.engineeringwithspringboot.longrunningtasks.export.JobView;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import com.engineeringwithspringboot.longrunningtasks.queue.JobQueue;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What every contract needs: the strategy under test, a fresh account per test (so tests never
 * see each other's jobs), and questions about the database state those jobs left behind.
 */
@LongRunningTasksIntegrationTest
public abstract class ExportContractSupport {

    private static final AtomicLong ACCOUNTS = new AtomicLong();

    @Autowired
    protected Map<String, ExportStrategy> strategies;

    @Autowired
    protected JobStore jobs;

    @Autowired
    protected JobQueue queue;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected FailureInjector failures;

    /** The bean name of the strategy under test, e.g. {@code "heartbeat"}. */
    protected abstract String strategyKey();

    protected ExportStrategy strategy() {
        return strategies.get(strategyKey());
    }

    @AfterEach
    void resetFailures() {
        failures.reset();
    }

    protected static long newAccount() {
        return ACCOUNTS.incrementAndGet();
    }

    protected long submit(ExportRequest request) {
        var submission = strategy().submit(request, null);
        if (submission instanceof Submission.Rejected) {
            throw new AssertionError("unexpectedly refused: " + submission);
        }
        return submission.jobId();
    }

    protected List<JobView> jobsOf(long account) {
        return jobs.forAccount(account);
    }

    protected Job.Status status(long jobId) {
        return jobs.find(jobId).orElseThrow().status();
    }

    protected int attempts(long jobId) {
        return jobs.find(jobId).orElseThrow().attempts();
    }

    /** How often this account's export was started, over all of its jobs: the work we paid for. */
    protected long renders(long account) {
        return jobsOf(account).stream().mapToLong(JobView::attempts).sum();
    }

    protected long notifications(long account) {
        return jdbc.sql("select count(*) from notifications where account_id = :account")
                .param("account", account).query(Long.class).single();
    }

    protected void awaitStatus(long jobId, Job.Status expected, Duration atMost) {
        await().atMost(atMost).pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(status(jobId)).as("status of job %d", jobId).isEqualTo(expected));
    }

    /** Wait for every job of the account to stop running: none left PENDING or PROCESSING. */
    protected boolean settles(long account, Duration atMost) {
        return eventually(atMost, () -> jobsOf(account).stream()
                .noneMatch(j -> j.status() == Job.Status.PENDING || j.status() == Job.Status.PROCESSING));
    }

    /** Like Awaitility, but answers instead of throwing, so a test can report several facts at once. */
    protected static boolean eventually(Duration atMost, BooleanSupplier condition) {
        long deadline = System.nanoTime() + atMost.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }
}
