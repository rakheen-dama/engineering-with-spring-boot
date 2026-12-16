package com.engineeringwithspringboot.youtube.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Bucket;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.video.upload.UploadHooks;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The multipart upload's machinery against the abandoned-upload sweep, with the interleavings built by seams
 * ({@link UploadHooks}): a completion that claims an upload after the sweep read it as stale must win; an abort that
 * fails must be retried. The sweep abandons uploads untouched for 2 s here, every 500 ms.
 */
class UploadRacesTest extends SystemTest {

    /** Holds the sweep before it abandons chosen videos, until released; fails the first abort of chosen videos. */
    static final class Seams implements UploadHooks {

        final Set<UUID> holdAbandon = ConcurrentHashMap.newKeySet();
        final Set<UUID> failAbortOnce = ConcurrentHashMap.newKeySet();
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void beforeAbandon(UUID videoId) throws InterruptedException {
            if (holdAbandon.contains(videoId)) {
                held.countDown();
                release.await(60, TimeUnit.SECONDS);
            }
        }

        @Override
        public void beforeAbort(UUID videoId) {
            if (failAbortOnce.remove(videoId)) {
                throw new IllegalStateException("storage unavailable (test seam)");
            }
        }
    }

    private final Seams seams = new Seams();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.VIDEO, seams)
                .set(Service.VIDEO, "video.upload.abandon-after", "2s");
    }

    @Test
    void aCompletionAfterTheSweepReadTheUploadWins() throws Exception {
        var id = uploader.uploadPartsOnly("Race", Media.camcorder(12, 2000));
        seams.holdAbandon.add(id);
        // The upload goes stale (2 s); the sweep reads it and stops just before abandoning it.
        assertThat(seams.held.await(20, TimeUnit.SECONDS)).as("the sweep reached the upload").isTrue();

        api.complete(id);                               // the client completes in between
        seams.release.countDown();                      // and the sweep goes on with what it read

        api.awaitStatus(id, "READY", PROCESSING);
    }

    @Test
    void anAbortThatFailsIsRetried() {
        var started = uploader.start("Abandoned", Media.camcorder(40, 9000), 6 * 1024 * 1024);
        seams.failAbortOnce.add(started.id());

        api.awaitStatus(started.id(), "ABANDONED", Duration.ofSeconds(30));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(Bucket.openUploads(system.bucket(), "uploads/" + started.id()))
                        .as("multipart uploads storage still keeps parts for").isEmpty());
        assertThat(seams.failAbortOnce).as("the first abort failed").doesNotContain(started.id());
    }
}
