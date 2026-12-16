package com.engineeringwithspringboot.youtube.systemtests.ep04b;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Media;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.youtube.systemtests.support.Workflows;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 4b's contract: what the pipeline's steps hand each other stays small, whatever the video's size. A 30 s
 * video makes 45 segments (about 5 MB across the ladder); Temporal records every activity's input and result in the
 * workflow's history and refuses a payload over 2 MB (its documented limit; the history stops at 50 MB). The
 * contract: the video becomes READY, and the history (as Temporal reports it) stays under 256 KB.
 */
public abstract class HandoffContract extends SystemTest {

    static final long HISTORY_LIMIT = 256 * 1024;

    protected abstract String handoff();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PROCESSING, "processing.handoff", handoff());
    }

    @Test
    void aLongVideosSegmentsStayOutOfTheWorkflowHistory() {
        var id = uploader.upload("Handoff", Media.camcorder(30, 2000));

        // READY, or the workflow can't get there: it ended, or Temporal keeps refusing what its code asks for.
        await().atMost(PROCESSING).pollInterval(Duration.ofMillis(300)).until(() ->
                api.video(id).get("status").asString().equals("READY")
                        || Workflows.find(id).map(run -> run.closed() || run.stuck()).orElse(false));

        var run = Workflows.describe(id);
        System.out.printf("%s: %s, workflow task attempt %d, history %d events, %d bytes%n", handoff(), run.status(),
                run.workflowTaskAttempt(), run.historyEvents(), run.historyBytes());
        assertThat(api.video(id).get("status").asString())
                .as("the video's status (workflow %s, workflow task attempt %d)", run.status(), run.workflowTaskAttempt())
                .isEqualTo("READY");
        assertThat(run.historyBytes()).as("workflow history bytes").isLessThan(HISTORY_LIMIT);
    }
}
