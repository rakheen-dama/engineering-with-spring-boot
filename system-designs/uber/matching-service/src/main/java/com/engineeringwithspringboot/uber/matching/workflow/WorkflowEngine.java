package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.engine.Engine;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.SmartLifecycle;

/** Every search is a workflow on Temporal ({@link MatchWorkflowImpl}); this only starts them and passes answers on. */
public class WorkflowEngine implements Engine, SmartLifecycle {

    private final TemporalWorkers temporal;
    private final MatchingProperties properties;
    private volatile boolean running;

    public WorkflowEngine(TemporalWorkers temporal, MatchingProperties properties) {
        this.temporal = temporal;
        this.properties = properties;
    }

    /** Kafka delivers at least once: a second start of the same ride, even after its search has ended, is refused. */
    @Override
    public void start(RideRequest ride) {
        var workflow = temporal.client().newWorkflowStub(MatchWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(properties.temporal().taskQueue()).setWorkflowId(id(ride.rideId()))
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE).build());
        try {
            WorkflowClient.start(workflow::match, ride, properties.rules());
        } catch (WorkflowExecutionAlreadyStarted e) {
            // that search is on its way, or over
        }
    }

    @Override
    public void declined(UUID rideId, UUID offerId) {
        signal(rideId, workflow -> workflow.declined(offerId.toString()));
    }

    @Override
    public void closed(UUID rideId) {
        signal(rideId, MatchWorkflow::closed);
    }

    private void signal(UUID rideId, Consumer<MatchWorkflow> signal) {
        try {
            signal.accept(temporal.client().newWorkflowStub(MatchWorkflow.class, id(rideId)));
        } catch (WorkflowNotFoundException e) {
            // the search is over
        }
    }

    private String id(UUID rideId) {
        return properties.temporal().taskQueue() + "-ride-" + rideId;
    }

    @Override
    public void start() {
        temporal.start();
        running = true;
    }

    @Override
    public void stop() {
        temporal.stop();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Workers before the Kafka listeners when it starts, after them when it stops. */
    @Override
    public int getPhase() {
        return 0;
    }
}
