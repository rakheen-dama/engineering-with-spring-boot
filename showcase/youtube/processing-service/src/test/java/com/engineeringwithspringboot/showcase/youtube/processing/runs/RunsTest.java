package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Infra;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.workflowservice.v1.TerminateWorkflowExecutionRequest;
import io.temporal.opentracing.OpenTracingOptions;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunsTest {

    /** Its first step is still ahead, so nobody has said whose clip it is: that is "no run yet", not "Temporal is away". */
    @Test
    void aRunThatHasJustBegunHasNothingToShow() {
        var settings = new ProcessingProperties(new ProcessingProperties.Temporal(Infra.temporalAddress(), Infra.FAKES, 3,
                Duration.ofSeconds(1), Duration.ofMinutes(1)), null, null, null);
        try (var temporal = new TemporalLink(settings)) {
            var runs = new Runs(temporal, settings, OpenTracingOptions.getDefaultInstance());
            var id = UUID.randomUUID();
            assertThat(runs.look(id)).as("no run").isEmpty();
            assertThat(runs.start(id, Instant.now(), Instant.now())).isTrue();           // and no worker here to begin it
            assertThat(runs.look(id)).as("a run that has only just begun").isEmpty();
            temporal.service().blockingStub().terminateWorkflowExecution(
                    TerminateWorkflowExecutionRequest.newBuilder().setNamespace(Infra.FAKES)
                            .setWorkflowExecution(WorkflowExecution.newBuilder()
                                    .setWorkflowId(Runs.id(id))).build());
        }
    }
}
