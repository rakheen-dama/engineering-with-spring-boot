package com.engineeringwithspringboot.youtube.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 9's contract on order: reports arrive late and out of order (a phone on a train sends what it queued, a
 * retried request lands after the next one), and the position a viewer resumes at must be where they really are.
 * A late report from an earlier viewing, or an earlier report of the same viewing, changes nothing; a seek backwards
 * in the current viewing is kept (the latest position isn't the furthest).
 */
public abstract class ProgressOrderContract extends SystemTest {

    protected abstract String order();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.progress.store", "write-behind")
                .set(Service.VIDEO, "video.progress.order", order());
    }

    @Test
    void aLateReportFromAnEarlierViewingDoesntMoveThePositionBack() {
        var video = UUID.randomUUID();
        var viewer = viewer();
        long phone = api.startViewing(viewer, video).get("session").asLong();
        for (int seq = 1; seq <= 10; seq++) {
            api.report(viewer, video, phone, seq, seq * 5.0);       // on the phone, to 50 s
        }
        var tv = api.startViewing(viewer, video);                   // then on the TV, from where the phone was
        assertThat(tv.get("positionSeconds").asDouble()).isEqualTo(50.0);
        for (int seq = 1; seq <= 14; seq++) {
            api.report(viewer, video, tv.get("session").asLong(), seq, 50 + seq * 5.0);   // to 120 s
        }

        api.report(viewer, video, phone, 11, 55.0);                 // the phone's last report, delivered late

        assertThat(api.resumeAt(viewer, video)).as("where the viewer resumes").isEqualTo(120.0);
    }

    @Test
    void anEarlierReportOfTheSameViewingArrivingLateIsIgnored() {
        var video = UUID.randomUUID();
        var viewer = viewer();
        long session = api.startViewing(viewer, video).get("session").asLong();
        api.report(viewer, video, session, 6, 60.0);
        api.report(viewer, video, session, 5, 50.0);                // overtaken by report 6 on the way

        assertThat(api.resumeAt(viewer, video)).as("where the viewer resumes").isEqualTo(60.0);
    }

    @Test
    void aSeekBackwardsIsKept() {
        var video = UUID.randomUUID();
        var viewer = viewer();
        long session = api.startViewing(viewer, video).get("session").asLong();
        api.report(viewer, video, session, 1, 100.0);
        api.report(viewer, video, session, 2, 30.0);                // the viewer went back to 30 s

        assertThat(api.resumeAt(viewer, video)).as("where the viewer resumes").isEqualTo(30.0);
    }

    private static String viewer() {
        return "viewer-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
