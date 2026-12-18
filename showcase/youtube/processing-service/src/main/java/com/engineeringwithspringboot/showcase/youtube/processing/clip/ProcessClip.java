package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/** One clip, from the uploaded file to one that plays (contracts/README.md, "Runs in Temporal"). */
@WorkflowInterface
public interface ProcessClip {

    /**
     * @param completedAt when storage had the whole file; null when nobody said
     * @param heardAt     when storage told us; null when we found the clip by asking video-service
     * @param pauseMax    the longest wait between two tries while something is away
     * @param giveUpAfter how long to go on trying
     */
    record Order(String clipId, Instant completedAt, Instant heardAt, Duration pauseMax, Duration giveUpAfter) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Outcome(String outcome, String reason) {

        static Outcome published() {
            return new Outcome("published", null);
        }

        static Outcome refused(Reason reason) {
            return new Outcome("refused", reason.key());
        }

        static Outcome nothingToDo(String reason) {
            return new Outcome("nothing-to-do", reason);
        }
    }

    /**
     * How far it is, as far as the run itself knows: what is running at this moment only Temporal knows.
     *
     * @param owner whom it may be shown to; null until video-service has said
     * @param ended of sound and still, what is done: {@code processing} has no place for them
     * @param lost  pieces that were being transcoded when a worker died
     */
    record View(Order order, String owner, Processing processing, Set<String> ended, int lost) {
    }

    @WorkflowMethod(name = "ProcessClip")
    Outcome process(Order order);

    @QueryMethod(name = "view")
    View view();
}
