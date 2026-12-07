package com.engineeringwithspringboot.longrunningtasks.export;

import com.engineeringwithspringboot.longrunningtasks.demo.FailureInjector;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Random;
import org.springframework.stereotype.Component;

/**
 * The stand-in for the slow part. Each page keeps one CPU core busy hashing for
 * {@code pageMillis}, so an export of 40 pages at 100 ms really costs 4 seconds of CPU. That is
 * the point of episode 1: work like this, done inside a web request, competes with every
 * other request for the same cores.
 */
@Component
public class Renderer {

    private final FailureInjector failures;

    public Renderer(FailureInjector failures) {
        this.failures = failures;
    }

    /**
     * @param maxRunTime episode 7: stop with {@link Overrun} once the job has run this long
     *                   ({@code null} = no limit).
     */
    public String render(Job job, Duration maxRunTime) {
        var sha = sha256();
        var page = new byte[4096];
        new Random(job.id()).nextBytes(page);
        long start = System.nanoTime();
        for (int n = 1; n <= job.pages(); n++) {
            failures.duringRender(job, n);
            long pageEnd = System.nanoTime() + job.pageMillis() * 1_000_000L;
            while (System.nanoTime() < pageEnd) {
                sha.update(page);
                Thread.yield(); // a virtual thread (episode 1) gives its carrier to other requests
            }
            if (maxRunTime != null && System.nanoTime() - start > maxRunTime.toNanos() && n < job.pages()) {
                throw new Overrun(job.id());
            }
        }
        return "export-%d.csv (%d pages, sha256 %s)".formatted(
                job.id(), job.pages(), HexFormat.of().formatHex(sha.digest(), 0, 8));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
