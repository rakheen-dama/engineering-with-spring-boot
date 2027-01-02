package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationErrorCategory;
import io.temporal.failure.ApplicationFailure;

/**
 * How a task says why it failed. Temporal keeps and shows these, so they hold our own words only: what ffmpeg or storage said
 * is in the log.
 */
final class Failures {

    private static final String REFUSED = "refused";

    private Failures() {
    }

    /** {@code forGood}: else it is tried again. */
    static ApplicationFailure refused(Reason reason, boolean forGood) {
        return failure("the file was refused: " + reason.key(), REFUSED).setNonRetryable(forGood).setDetails(reason.key()).build();
    }

    static ApplicationFailure tryAgain(String message) {
        return failure(message, "away").build();
    }

    /** Nobody's file is refused for that: the run fails, and its id is free for the next one. */
    static ApplicationFailure bug(String message) {
        return ApplicationFailure.newBuilder().setMessage(message).setType("bug").setNonRetryable(true).build();
    }

    /** Benign: the SDK doesn't log each with its stack; what is worth a line has one already. */
    private static ApplicationFailure.Builder failure(String message, String type) {
        return ApplicationFailure.newBuilder().setMessage(message).setType(type).setCategory(ApplicationErrorCategory.BENIGN);
    }

    /** Why the file is refused after one of the steps that make something failed for good: else it went on failing for a day. */
    static Reason reason(ActivityFailure failure) {
        return failure.getCause() instanceof ApplicationFailure cause && cause.getType().equals(REFUSED) && cause.isNonRetryable()
                ? Reason.of(cause.getDetails().get(0, String.class)) : Reason.GAVE_UP;
    }
}
