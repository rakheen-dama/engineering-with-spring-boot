package com.engineeringwithspringboot.showcase.uber.matching.search;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.util.List;

/**
 * All riders of one region who look at the same moment, matched together. At most one per region is open, whichever instances
 * the riders' own searches run on.
 */
@WorkflowInterface
public interface BatchWorkflow {

    /** The answer when a batch couldn't choose at all. Not the same as null, "nobody is left for you". */
    String FAILED = "";

    /** @param window how long the first rider waits for others */
    @WorkflowMethod
    void run(Duration window, List<Rider> waiting);

    @SignalMethod
    void join(Rider rider);
}
