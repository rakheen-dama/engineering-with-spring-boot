package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClipRun;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Queues;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Infra;
import io.temporal.activity.DynamicActivity;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.workflowservice.v1.TerminateWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

class RunsTest {

    private static final ProcessingProperties SETTINGS = new ProcessingProperties(new ProcessingProperties.Temporal(Infra.temporalAddress(), Infra.FAKES, 3,
                Duration.ofSeconds(1), Duration.ofMinutes(1)), null, null, null);

    /** Its first step is still ahead, so nobody has said whose clip it is: that is "no run yet", not "Temporal is away". */
    @Test
    void aRunThatHasJustBegunHasNothingToShow() {
        try (var temporal = new TemporalLink(SETTINGS)) {
            var runs = new Runs(temporal, SETTINGS, OpenTracingOptions.getDefaultInstance());
            var id = UUID.randomUUID();
            assertThat(runs.look(id)).as("no run").isEmpty();
            assertThat(runs.start(id, Instant.now(), Instant.now())).isTrue();           // and no worker here to begin it
            assertThat(runs.look(id)).as("a run that has only just begun").isEmpty();
            terminate(temporal, id);
        }
    }

    /** A run that failed and the one after it have the same name: what is said about one must not be mixed with the other. */
    @Test
    void theViewIsOfTheRunThatWasAskedFor() {
        try (var temporal = new TemporalLink(SETTINGS)) {
            var runs = new Runs(temporal, SETTINGS, OpenTracingOptions.getDefaultInstance());
            var workers = WorkerFactory.newInstance(WorkflowClient.newInstance(temporal.service(),
                    WorkflowClientOptions.newBuilder().setNamespace(Infra.FAKES).build()));
            var asked = new AtomicInteger();
            var worker = workers.newWorker(Queues.CLIPS);
            worker.registerWorkflowImplementationTypes(ProcessClipRun.class);
            worker.registerActivitiesImplementations((DynamicActivity) arguments -> {        // the first is refused, the second waits
                throw asked.incrementAndGet() == 1 ? ApplicationFailure.newNonRetryableFailure("no", "bug")
                        : ApplicationFailure.newFailure("later", "away");
            });
            workers.start();
            try {
                var id = UUID.randomUUID();
                var first = Instant.parse("2026-12-18T10:00:00Z");
                runs.start(id, first, first);
                var run = Awaitility.await().ignoreExceptions().until(() -> runs.look(id).orElseThrow().tasks().getWorkflowExecutionInfo(),
                        info -> info.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_FAILED)
                        .getExecution().getRunId();
                var second = first.plusSeconds(60);
                runs.start(id, second, second);
                assertThat(runs.view(id, run).order().completedAt()).isEqualTo(first);
                assertThat(Awaitility.await().until(() -> runs.look(id), Optional::isPresent).orElseThrow().view().order()
                        .completedAt()).isEqualTo(second);
                terminate(temporal, id);
            } finally {
                workers.shutdownNow();
            }
        }
    }

    private static void terminate(TemporalLink temporal, UUID id) {
        temporal.service().blockingStub().terminateWorkflowExecution(
                TerminateWorkflowExecutionRequest.newBuilder().setNamespace(Infra.FAKES)
                        .setWorkflowExecution(WorkflowExecution.newBuilder().setWorkflowId(Runs.id(id))).build());
    }
}
