package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.Ids;
import com.engineeringwithspringboot.showcase.uber.matching.search.MatchWorkflow;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/** Starts searches, and tells them what has happened to their rides. */
@Component
public class Searches {

    /** Temporal can't now: said in the log once, and trying again is right. */
    public static final class Away extends RuntimeException {
        Away() {
            super("Temporal isn't answering", null, false, false);
        }
    }

    /** Whatever happens: a search ends with its minute. */
    private static final Duration AT_MOST = Duration.ofMinutes(5);
    private static final Set<Status.Code> AWAY = EnumSet.of(Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED,
            Status.Code.CANCELLED, Status.Code.RESOURCE_EXHAUSTED);

    private final TemporalLink link;
    private final WorkflowClient client;
    private final MatchingProperties properties;

    Searches(TemporalLink link, WorkflowClient client, MatchingProperties properties) {
        this.link = link;
        this.client = client;
        this.properties = properties;
    }

    /** Returns once Temporal has it. Said twice, also after the search has ended, it is one search. */
    public void start(RideRequest ride) {
        var search = client.newWorkflowStub(MatchWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(properties.temporal().taskQueue()).setWorkflowId(Ids.search(ride.rideId()))
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .setWorkflowExecutionTimeout(AT_MOST).build());
        ask(() -> {
            try {
                WorkflowClient.start(search::match, ride, properties.search());
            } catch (WorkflowExecutionAlreadyStarted e) {
                // it is on its way, or over
            }
        });
    }

    public void declined(UUID rideId, UUID offerId) {
        signal(rideId, search -> search.declined(offerId.toString()));
    }

    public void closed(UUID rideId) {
        signal(rideId, MatchWorkflow::closed);
    }

    private void signal(UUID rideId, Consumer<MatchWorkflow> signal) {
        ask(() -> {
            try {
                signal.accept(client.newWorkflowStub(MatchWorkflow.class, Ids.search(rideId)));
            } catch (WorkflowNotFoundException e) {
                // the search is over, or hasn't begun: ride-service refuses its next offer
            }
        });
    }

    private void ask(Runnable question) {
        try {
            question.run();
        } catch (RuntimeException e) {
            for (Throwable why = e; why != null; why = why.getCause()) {
                if (why instanceof StatusRuntimeException said && AWAY.contains(said.getStatus().getCode())) {
                    link.failed(said);
                    throw new Away();
                }
            }
            throw e;
        }
    }
}
