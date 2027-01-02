package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/** One draft, from the uploaded file to a post (contracts/media.md, "The workflow"). */
@WorkflowInterface
public interface PrepareMedia {

    /**
     * @param completedAt when storage had the whole file; null when nobody said
     * @param heardAt     when storage told us; null when we found the draft by asking post-service
     * @param pauseMax    the longest wait between two tries while something is away
     * @param giveUpAfter how long to go on trying
     */
    record Order(String draftId, Instant completedAt, Instant heardAt, Duration pauseMax, Duration giveUpAfter) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Outcome(String outcome, String postId, String reason) {

        static Outcome posted(String postId) {
            return new Outcome("posted", postId, null);
        }

        static Outcome refused(Reason reason) {
            return new Outcome("refused", null, reason.key());
        }

        static Outcome nothingToDo(String reason) {
            return new Outcome("nothing-to-do", null, reason);
        }
    }

    /** How far it is. That a task still waits for its turn only Temporal knows. */
    enum Stage { CHECKING, CUTTING, MAKING, PUBLISHING, FINISHED }

    /**
     * How far it is, as far as the run itself knows.
     *
     * @param ownerId whom it may be shown to; null until post-service has said
     * @param pieces  how many there will be; 0 until a video is cut, and for a photo
     * @param tries   how often ffmpeg was started on those that are done; {@code lost}: how many of these ended with a worker that died
     * @param ended   the names of all tasks that are done
     */
    record View(Order order, String ownerId, Stage stage, int pieces, int done, int tries, int lost, Set<String> ended) {
    }

    @WorkflowMethod(name = "PrepareMedia")
    Outcome prepare(Order order);

    @QueryMethod(name = "view")
    View view();
}
