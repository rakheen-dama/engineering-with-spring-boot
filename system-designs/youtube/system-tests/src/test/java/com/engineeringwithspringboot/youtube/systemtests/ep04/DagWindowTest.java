package com.engineeringwithspringboot.youtube.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * The DAG never has more than {@code max-pending-transcodes} transcodes scheduled at once (Temporal refuses an
 * activity past 2,000 pending in one run; a 22-minute video at 2 s segments and 3 rungs would need 2,001). Here the
 * window is 2 with 4 free slots: the slots never all fill, and the video still gets all 18 transcodes.
 */
class DagWindowTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.temporal.max-pending-transcodes", 2)
                .set(Service.PROCESSING, "processing.temporal.transcode-slots", 4);
    }

    @Test
    void atMostTheWindowOfTranscodesIsScheduledAtOnce() {
        hooks.waitForOverlap(Duration.ofSeconds(3));       // the first transcode waits for company that can't exceed 2
        try {
            var video = uploadAndProcess("Window", Media.camcorder(12, 2000));

            var id = id(video).toString();
            assertThat(hooks.peak(id)).as("the most transcodes that ran at once (window 2, 4 slots)").isEqualTo(2);
            assertThat(hooks.transcodesStarted(id)).as("transcodes").isEqualTo(18);
        } finally {
            hooks.waitForOverlap(Duration.ZERO);
        }
    }
}
