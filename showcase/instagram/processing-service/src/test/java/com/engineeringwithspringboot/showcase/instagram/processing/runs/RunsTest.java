package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMediaRun;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.Queues;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Gate;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused;
import io.grpc.StatusRuntimeException;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class RunsTest {

    private static final ProcessingProperties SETTINGS = settings(Infra.temporalAddress());

    private static ProcessingProperties settings(String temporal) {
        return new ProcessingProperties(new ProcessingProperties.Temporal(temporal, Infra.FAKES, 1, 1, Duration.ofSeconds(1), Duration.ofMinutes(1)),
                null, null, null, null, null);
    }

    /** Nobody asks for its health here: whose request meets the outage says so, and whose is answered again. */
    @Test
    void aRequestThatMeetsAnOutageSaysSo(CapturedOutput log) {
        var gate = new Gate(Infra.temporalPort());
        try (var temporal = new TemporalLink(settings("127.0.0.1:" + gate.port()))) {
            var runs = new Runs(temporal, SETTINGS, OpenTracingOptions.getDefaultInstance());
            assertThat(runs.look(UUID.randomUUID())).isEmpty();
            gate.shut();
            for (int i = 0; i < 3; i++) {
                assertThatThrownBy(() -> runs.start(UUID.randomUUID(), Instant.now(), Instant.now())).isInstanceOf(Refused.class);
                assertThatThrownBy(() -> runs.look(UUID.randomUUID())).isInstanceOf(Refused.class);
            }
            assertThat(lines(log, "Temporal isn't answering")).isEqualTo(1);
            gate.open();
            Awaitility.await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
                runs.look(UUID.randomUUID());                                     // "no such run" is an answer
                return lines(log, "Temporal is back") == 1;
            });
            assertThat(lines(log, "Temporal isn't answering")).isEqualTo(1);
        } finally {
            gate.shut();
        }
    }

    /** A run is asked through Temporal, but it is a worker that answers. */
    @Test
    void aWorkerThatIsGoneIsNotTemporalsOutage(CapturedOutput log) {
        try (var temporal = new TemporalLink(SETTINGS)) {
            var runs = new Runs(temporal, SETTINGS, OpenTracingOptions.getDefaultInstance());
            var workers = WorkerFactory.newInstance(WorkflowClient.newInstance(temporal.service(),
                    WorkflowClientOptions.newBuilder().setNamespace(Infra.FAKES).build()));
            var worker = workers.newWorker(Queues.STEPS);
            worker.registerWorkflowImplementationTypes(PrepareMediaRun.class);
            worker.registerActivitiesImplementations((DynamicActivity) arguments -> {
                throw ApplicationFailure.newFailure("later", "away");
            });
            workers.start();
            var id = UUID.randomUUID();
            try {
                runs.start(id, Instant.now(), Instant.now());
                Awaitility.await().until(() -> runs.look(id), Optional::isPresent);
            } finally {
                workers.shutdownNow();
                workers.awaitTermination(10, TimeUnit.SECONDS);
            }
            try {
                assertThatThrownBy(() -> runs.look(id)).isInstanceOf(Refused.class);
                assertThat(runs.start(id, Instant.now(), Instant.now())).as("it has a run: a no is an answer").isFalse();
                assertThat(lines(log, "Temporal isn't answering")).isZero();
            } finally {
                terminate(temporal, id);
            }
        }
    }

    private static long lines(CapturedOutput log, String text) {
        return log.getAll().lines().filter(line -> line.contains(text)).count();
    }

    /** Its first step is still ahead, so nobody has said whose draft it is: that is "no run yet", not "Temporal is away". */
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
            var worker = workers.newWorker(Queues.STEPS);
            worker.registerWorkflowImplementationTypes(PrepareMediaRun.class);
            worker.registerActivitiesImplementations((DynamicActivity) arguments -> {        // the first is refused, the second waits
                throw asked.incrementAndGet() == 1 ? ApplicationFailure.newNonRetryableFailure("no", "bug")
                        : ApplicationFailure.newFailure("later", "away");
            });
            workers.start();
            var id = UUID.randomUUID();
            try {
                var first = Instant.parse("2027-01-02T10:00:00Z");
                runs.start(id, first, first);
                var run = Awaitility.await().ignoreExceptions().until(() -> runs.look(id).orElseThrow().tasks().getWorkflowExecutionInfo(),
                        info -> info.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_FAILED)
                        .getExecution().getRunId();
                var second = first.plusSeconds(60);
                runs.start(id, second, second);
                assertThat(runs.view(id, run).order().completedAt()).isEqualTo(first);
                assertThat(Awaitility.await().until(() -> runs.look(id), Optional::isPresent).orElseThrow().view().order()
                        .completedAt()).isEqualTo(second);
            } finally {
                workers.shutdownNow();
                workers.awaitTermination(10, TimeUnit.SECONDS);
                terminate(temporal, id);
            }
        }
    }

    private static void terminate(TemporalLink temporal, UUID id) {
        try {
            temporal.service().blockingStub().terminateWorkflowExecution(
                    TerminateWorkflowExecutionRequest.newBuilder().setNamespace(Infra.FAKES)
                            .setWorkflowExecution(WorkflowExecution.newBuilder().setWorkflowId(Runs.id(id))).build());
        } catch (StatusRuntimeException e) {
            // none is running: the test has failed before it had one, and says so itself
        }
    }
}
