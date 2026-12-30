package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.List;

/**
 * Episode 11: all riders of one region who asked within the same few seconds, matched together. There is at most one
 * open batch per region, whichever instances the riders' own workflows run on.
 */
@WorkflowInterface
public interface BatchWorkflow {

    /** The answer when a batch couldn't choose at all. Not the same as null, "nobody is left for you". */
    String FAILED = "";

    /**
     * A rider who is looking.
     *
     * @param round        goes back with the answer
     * @param passedOver   drivers who have been asked for this ride, or were busy a moment ago
     */
    record Rider(RideRequest ride, String round, int radiusMetres, List<String> passedOver) {
    }

    /** @param windowMillis how long the first rider waits for others */
    @WorkflowMethod
    void run(String idPrefix, long windowMillis, List<Rider> waiting);

    @SignalMethod
    void join(Rider rider);
}
