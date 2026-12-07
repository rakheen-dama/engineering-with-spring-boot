package com.engineeringwithspringboot.longrunningtasks.overload;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Episodes 6 and 8: Black Friday. The database slows down, so every worker stalls (demo knob),
 * while {@value #BURST} small exports arrive. Redis may use only {@value #HEADROOM} bytes more
 * than it does now, which holds about 6,000 waiting ids. Then the workers recover.
 */
public abstract class OverloadSupport extends ExportContractSupport {

    static final int BURST = 10_000;
    static final long HEADROOM = 32 * 1024;
    static final int CONCURRENT_CLIENTS = 32;

    @Autowired
    StringRedisTemplate redis;

    RedisMemory memory;

    record BurstResult(long account, List<Long> accepted, long rejected, List<Throwable> errors, long oomErrors,
                       long maxWaiting, boolean drained) {}

    @AfterEach
    void unlimitRedis() {
        if (memory != null) {
            memory.unlimited();
        }
    }

    BurstResult burst(Duration drainWithin) throws InterruptedException {
        memory = new RedisMemory(redis);
        long account = newAccount();
        long oomBefore = memory.oomErrors();
        var accepted = new ConcurrentLinkedQueue<Long>();
        var errors = new ConcurrentLinkedQueue<Throwable>();
        var rejected = new AtomicLong();
        var maxWaiting = new AtomicLong();

        memory.limitTo(memory.used() + HEADROOM);
        failures.stallWorkers();
        try (var sampler = Executors.newSingleThreadScheduledExecutor()) {
            sampler.scheduleAtFixedRate(() -> maxWaiting.accumulateAndGet(
                    queue.depth(strategyKey(), Pipeline.DEFAULT_QUEUE), Math::max), 0, 10, TimeUnit.MILLISECONDS);

            var clients = new Semaphore(CONCURRENT_CLIENTS);
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < BURST; i++) {
                    String key = "burst-" + account + "-" + i; // every export is a different action
                    clients.acquire();
                    executor.submit(() -> {
                        try {
                            switch (strategy().submit(new ExportRequest(account, 1, 0), key)) {
                                case Submission.Accepted a -> accepted.add(a.jobId());
                                case Submission.Rejected r -> rejected.incrementAndGet();
                                case Submission.Completed c -> throw new IllegalStateException("not a queued strategy");
                            }
                        } catch (Throwable e) {
                            errors.add(e);
                        } finally {
                            clients.release();
                        }
                    });
                }
            }
            failures.releaseWorkers(); // the database recovers
            boolean drained = eventually(drainWithin, () -> completed(account) == accepted.size());
            long oom = memory.oomErrors() - oomBefore;
            sampler.shutdownNow();
            return new BurstResult(account, List.copyOf(accepted), rejected.get(), List.copyOf(errors), oom,
                    maxWaiting.get(), drained);
        } finally {
            failures.releaseWorkers();
            memory.unlimited();
        }
    }

    long completed(long account) {
        return jdbc.sql("select count(*) from export_jobs where account_id = :account and status = 'COMPLETED'")
                .param("account", account).query(Long.class).single();
    }
}
