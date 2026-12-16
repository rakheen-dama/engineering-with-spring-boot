package com.engineeringwithspringboot.youtube.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Bucket;
import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 5's contract: an upload that stops part-way loses at most one part's worth of what was sent, even when the
 * client that resumes it knows nothing but the video's id (the first one crashed, or the user moved to another
 * device). The file is an 18 MB camcorder video: four parts of 5 MiB (S3's minimum part size). The connection drops at 75%. And an
 * upload nobody finishes is aborted, so storage stops keeping (and billing) its parts.
 */
public abstract class ResumableUploadContract extends SystemTest {

    static final long PART = 5 * 1024 * 1024;

    protected abstract String mode();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.upload.mode", mode())
                .set(Service.VIDEO, "video.upload.abandon-after", "15s");
    }

    @Test
    void aNewClientResumesAnInterruptedUploadLosingAtMostOnePart() throws IOException {
        var file = Media.camcorder(40, 9000);
        long size = Files.size(file);

        var first = uploader.start("Resumed", file, size * 3 / 4);       // the connection drops at 75%
        var second = uploader.resume(first.id(), file, Long.MAX_VALUE);   // a new client, knowing only the id

        long sent = first.bytesSent() + second.bytesSent();
        System.out.printf("%s: file %d bytes, sent %d + %d = %d (%.2fx)%n", mode(), size, first.bytesSent(),
                second.bytesSent(), sent, (double) sent / size);
        assertThat(first.finished()).isFalse();
        assertThat(second.finished()).isTrue();
        assertThat(sent).as("bytes sent in all for a %d-byte file", size).isLessThanOrEqualTo(size + PART);
        var video = api.awaitStatus(first.id(), "READY", PROCESSING);
        assertThat(video.get("playback").get("durationSeconds").asDouble()).as("the whole video arrived")
                .isCloseTo(40.0, within(0.5));
    }

    @Test
    void anAbandonedUploadIsAbortedAndStorageFreesItsParts() {
        var started = uploader.start("Abandoned", Media.camcorder(40, 9000), PART + 1024);

        var video = api.awaitStatus(started.id(), "ABANDONED", Duration.ofSeconds(60));

        assertThat(video.get("status").asString()).isEqualTo("ABANDONED");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(Bucket.openUploads(system.bucket(), "uploads/" + started.id()))
                        .as("multipart uploads storage still keeps parts for").isEmpty());
    }
}
