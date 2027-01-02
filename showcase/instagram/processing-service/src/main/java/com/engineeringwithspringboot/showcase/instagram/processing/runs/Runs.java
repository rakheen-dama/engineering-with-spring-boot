package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Order;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.View;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.Queues;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowException;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowTargetOptions;
import io.temporal.opentracing.OpenTracingClientInterceptor;
import io.temporal.opentracing.OpenTracingOptions;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The runs in Temporal: one per draft, named after it. Starting a draft that has a run, or had one that ended well, does
 * nothing, so it may be started as often as somebody thinks it should be. Once Temporal has forgotten a run, the new one's
 * first step asks post-service.
 */
@Component
public class Runs {

    private static final Logger log = LoggerFactory.getLogger(Runs.class);

    /** What Temporal knows (tasks, tries) and what the run itself knows, asked in this order: the second is never older. */
    record Seen(DescribeWorkflowExecutionResponse tasks, View view) {
    }

    /** A run's history: started, its first turn scheduled, begun, and over. */
    private static final int FIRST_STEP = 4;

    private final TemporalLink temporal;
    private final ProcessingProperties.Temporal settings;
    private final WorkflowClient starting;
    private final WorkflowClient looking;          // without traces: pages look once a second

    Runs(TemporalLink temporal, ProcessingProperties properties, OpenTracingOptions tracing) {
        this.temporal = temporal;
        this.settings = properties.temporal();
        var options = WorkflowClientOptions.newBuilder().setNamespace(settings.namespace());
        this.looking = WorkflowClient.newInstance(temporal.service(), options.build());
        this.starting = WorkflowClient.newInstance(temporal.service(),
                options.setInterceptors(new OpenTracingClientInterceptor(tracing)).build());
    }

    static String id(UUID draftId) {
        return "media-" + draftId;
    }

    /**
     * @param completedAt when storage had the file; null when it didn't say
     * @param heardAt     null when nobody told us
     * @return false: there is a run already, or was
     * @throws Refused when Temporal can't be reached
     */
    public boolean start(UUID draftId, Instant completedAt, Instant heardAt) {
        var run = starting.newWorkflowStub(PrepareMedia.class, WorkflowOptions.newBuilder()
                .setWorkflowId(id(draftId))
                .setTaskQueue(Queues.STEPS)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY)
                .build());
        var order = new Order(draftId.toString(), completedAt, heardAt, settings.retryPauseMax(), settings.giveUpAfter());
        return ask(() -> {
            try {
                temporal.ask(() -> WorkflowClient.start(run::prepare, order));
                log.info("draft {}: started", draftId);
                return true;
            } catch (WorkflowExecutionAlreadyStarted e) {
                return false;
            }
        });
    }

    Optional<Seen> look(UUID draftId) {
        var run = WorkflowExecution.newBuilder().setWorkflowId(id(draftId)).build();
        return ask(() -> {
            try {
                var tasks = temporal.ask(() -> temporal.service().blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest
                        .newBuilder().setNamespace(settings.namespace()).setExecution(run).build()));
                if (tasks.getWorkflowExecutionInfo().getHistoryLength() < FIRST_STEP) {
                    return Optional.empty();              // Temporal couldn't ask it anything yet
                }
                return Optional.of(new Seen(tasks, view(draftId, tasks.getWorkflowExecutionInfo().getExecution().getRunId())));
            } catch (WorkflowNotFoundException e) {
                return Optional.empty();
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                    return Optional.empty();
                }
                throw e;
            }
        });
    }

    /**
     * Of this run: the next one of the same draft may have begun since Temporal was asked about the tasks. A worker answers this, so no
     * answer doesn't mean that Temporal is away.
     */
    View view(UUID draftId, String runId) {
        return looking.newWorkflowStub(PrepareMedia.class,
                WorkflowTargetOptions.newBuilder().setWorkflowId(id(draftId)).setRunId(runId).build()).view();
    }

    private static <T> T ask(Supplier<T> call) {
        try {
            return call.get();
        } catch (StatusRuntimeException | WorkflowException e) {
            log.debug("Temporal didn't answer", e);          // if it is away, TemporalLink has said so once
            throw new Refused(Refused.Code.TEMPORAL_UNAVAILABLE);
        }
    }
}
