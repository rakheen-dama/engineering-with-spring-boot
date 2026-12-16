package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.ProcessingHooks;
import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VideoJob;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowOptions;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Starts a video's processing when storage says its upload finished. Storage delivers each event at least once (S3:
 * "designed to be delivered at least once", sometimes a minute or more late), so a start must survive a duplicate.
 * Episode 6 chooses the workflow id ({@code processing.dedupe}):
 * <ul>
 *   <li>{@code random-id} ❌: every event starts a run. A duplicate transcodes the whole video again.</li>
 *   <li>{@code video-id} ❌: the video's id. Temporal allows one open run per id, so a duplicate during processing is
 *       refused; but its default reuse policy (Allow Duplicate) lets a closed run's id start again, so a duplicate
 *       that arrives after processing finished transcodes the whole video again.</li>
 *   <li>{@code video-id-once}: the video's id with reuse policy Allow Duplicate Failed Only: a completed run's id
 *       can't start again (within the namespace's retention); a failed one can, so a redelivered event retries it.</li>
 * </ul>
 */
@Component
public class Starter {

    private static final Logger log = LoggerFactory.getLogger(Starter.class);

    public enum Outcome { STARTED, DUPLICATE }

    private final WorkflowClient client;
    private final ProcessingProperties properties;
    private final ProcessingHooks hooks;

    Starter(WorkflowClient client, ProcessingProperties properties, ObjectProvider<ProcessingHooks> hooks) {
        this.client = client;
        this.properties = properties;
        this.hooks = hooks.getIfAvailable(() -> ProcessingHooks.NONE);
    }

    public Outcome uploaded(String videoId, String sourceKey) {
        var workflowId = switch (properties.dedupe()) {
            case "random-id" -> "process-" + videoId + "-" + UUID.randomUUID();
            case "video-id", "video-id-once" -> "process-" + videoId;
            default -> throw new IllegalStateException("processing.dedupe: " + properties.dedupe());
        };
        var options = WorkflowOptions.newBuilder()
                .setTaskQueue(properties.temporal().taskQueue())
                .setWorkflowId(workflowId);
        if (properties.dedupe().equals("video-id-once")) {
            options.setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY);
        }
        var workflow = client.newWorkflowStub(ProcessVideoWorkflow.class, options.build());
        var job = new VideoJob(videoId, sourceKey, properties.output(), properties.pipeline(), properties.handoff(),
                properties.ladder(), properties.segment().toMillis() / 1000.0,
                properties.temporal().heartbeat().toMillis(), properties.temporal().maxPendingTranscodes());
        try {
            WorkflowClient.start(workflow::process, job);
        } catch (WorkflowExecutionAlreadyStarted e) {
            log.info("Video {}: workflow {} already started or finished; duplicate event ignored", videoId, workflowId);
            return Outcome.DUPLICATE;
        }
        hooks.workflowStarted(videoId, workflowId);
        return Outcome.STARTED;
    }
}
