package com.engineeringwithspringboot.temporal.transcode;

import static io.temporal.api.enums.v1.EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.client.WorkflowClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 7: the YouTube DAG. Split into segments, transcode them side by side, join in order. */
@TemporalIntegrationTest
abstract class TranscodeContractTest {

    static final int SEGMENTS = 8;

    @Autowired Map<String, TranscodeStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;

    private String videoId;
    private String workflowId;
    private List<String> renditions;

    abstract String strategy();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void transcode() throws Exception {
        videoId = UUID.randomUUID().toString();
        workflowId = strategies.get(strategy()).transcode(videoId, SEGMENTS);
        renditions = client.newUntypedWorkflowStub(workflowId).getResult(60, TimeUnit.SECONDS, List.class);
    }

    @Test
    void theRenditionsComeBackInSegmentOrderFromTheTranscodeQueue() {
        assertThat(renditions).containsExactlyElementsOf(
                IntStream.range(0, SEGMENTS).mapToObj(i -> videoId + "/segment-" + i + ".mp4").toList());
        assertThat(segmentsScheduled()).extracting(e -> e.getActivityTaskScheduledEventAttributes().getTaskQueue().getName())
                .containsOnly("transcode");
    }

    @Test
    void oneWorkflowTaskSchedulesEverySegment() {
        assertThat(segmentsScheduled())
                .as("workflow tasks that scheduled a segment (each event names the task that scheduled it)")
                .extracting(e -> e.getActivityTaskScheduledEventAttributes().getWorkflowTaskCompletedEventId())
                .hasSize(SEGMENTS)
                .containsOnly(segmentsScheduled().getFirst().getActivityTaskScheduledEventAttributes().getWorkflowTaskCompletedEventId());
    }

    private List<HistoryEvent> segmentsScheduled() {
        return reports.events(workflowId, EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName().equals("TranscodeSegment"))
                .toList();
    }
}
