package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationErrorCategory;
import io.temporal.failure.ApplicationFailure;
import java.util.Optional;

/**
 * How a task says why it failed. Temporal keeps and shows these, so they hold our own words only: what ffmpeg or storage said
 * is in the log.
 */
final class Failures {

    private static final String REFUSED = "refused";
    private static final String BUG = "bug";
    private static final String UNWANTED = "unwanted";

    private Failures() {
    }

    /** {@code forGood}: else it is tried again. */
    static ApplicationFailure refused(Reason reason, boolean forGood, MediaTasks.PieceDone soFar) {
        return failure("the file was refused: " + reason.key(), REFUSED).setNonRetryable(forGood)
                .setDetails(reason.key(), soFar).build();
    }

    static ApplicationFailure tryAgain(String message) {
        return failure(message, "away").build();
    }

    static ApplicationFailure bug(String message) {
        return ApplicationFailure.newBuilder().setMessage(message).setType(BUG).setNonRetryable(true).build();
    }

    /** Also a bug, but one that says for certain that the clip isn't published and won't be. */
    static ApplicationFailure unwanted(String message) {
        return ApplicationFailure.newBuilder().setMessage(message).setType(UNWANTED).setNonRetryable(true).build();
    }

    static boolean unwanted(ActivityFailure failure) {
        return failure.getCause() instanceof ApplicationFailure cause && cause.getType().equals(UNWANTED);
    }

    /** Benign: the SDK doesn't log each with its stack; what is worth a line has one already. */
    private static ApplicationFailure.Builder failure(String message, String type) {
        return ApplicationFailure.newBuilder().setMessage(message).setType(type).setCategory(ApplicationErrorCategory.BENIGN);
    }

    /** Why the clip is refused after a step failed for good; empty for a bug, which refuses nobody's clip. */
    static Optional<Reason> reason(ActivityFailure failure) {
        if (failure.getCause() instanceof ApplicationFailure cause) {
            if (cause.getType().equals(REFUSED) && cause.isNonRetryable()) {
                return Optional.of(Reason.of(cause.getDetails().get(0, String.class)));
            }
            if (cause.getType().equals(BUG)) {
                return Optional.empty();
            }
        }
        return Optional.of(Reason.GAVE_UP);
    }

    /** What a refused piece knew about its tries. */
    static Optional<MediaTasks.PieceDone> soFar(ActivityFailure failure) {
        return failure.getCause() instanceof ApplicationFailure cause && cause.getType().equals(REFUSED)
                ? Optional.ofNullable(cause.getDetails().get(1, MediaTasks.PieceDone.class)) : Optional.empty();
    }
}
