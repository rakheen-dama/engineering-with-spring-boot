package com.engineeringwithspringboot.showcase.strava.companions.saving;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import java.util.List;
import org.springframework.http.HttpMethod;

/**
 * Saving one finished recording (contracts/recording.md, "Saving"): its points in chunks, each at its position, then "that was
 * all of it". One that stops halfway goes on later from the first point the server isn't known to have.
 */
public final class Upload {

    public enum Result { SAVED, LATER, REFUSED }

    private static final int ROUNDS = 4;

    record Complete(Type type, List<StateChange> states, int points) {
    }

    private final Fellmark fellmark;
    private final Recording recording;
    private final int chunk;
    private final String address;
    private int next;                     // the first point the server isn't known to have
    private String refusal = "";

    private Upload(Fellmark fellmark, Recording recording, int chunk, int next) {
        this.fellmark = fellmark;
        this.recording = recording;
        this.chunk = chunk;
        this.next = next;
        this.address = "/api/athletes/" + recording.athleteId() + "/activities/" + recording.id();
    }

    public static Upload of(Fellmark fellmark, Recording recording, int chunk) {
        return new Upload(fellmark, recording, chunk, 0);
    }

    /** For one that was probably saved before: asks whether it is complete, and sends points only if it isn't. */
    public static Upload askingFirst(Fellmark fellmark, Recording recording, int chunk) {
        return new Upload(fellmark, recording, chunk, recording.size());
    }

    public Result go() {
        for (int round = 0; round <= ROUNDS; round++) {
            while (next < recording.size()) {
                int end = Math.min(recording.size(), next + chunk);
                var answer = fellmark.askPatiently(recording.athleteId(), HttpMethod.PUT, address + "/points/" + next,
                        Columns.of(recording.points(next, end)));
                if (answer.then() != Answer.Then.GO_ON) {
                    return notNow(answer);
                }
                next = end;
            }
            var answer = fellmark.askPatiently(recording.athleteId(), HttpMethod.PUT, address,
                    new Complete(recording.type(), recording.states(), recording.size()));
            if (answer.then() == Answer.Then.GO_ON) {
                return isThis(answer) ? Result.SAVED : Result.LATER;
            }
            if (answer.then() != Answer.Then.SEND_FROM_MISSING || answer.missingFrom() < 0 || answer.missingFrom() >= recording.size()) {
                return notNow(answer);
            }
            next = answer.missingFrom();
        }
        return Result.LATER;
    }

    /** A 200 of somebody else, a hotel's sign-in page say, is no reason to forget the only copy there is. */
    private boolean isThis(Answer answer) {
        return answer.text("activityId").equalsIgnoreCase(recording.id().toString());
    }

    private Result notNow(Answer answer) {
        if (answer.then() != Answer.Then.STOP) {
            return Result.LATER;
        }
        refusal = answer.code().matches("[a-z-]+") ? answer.code() : String.valueOf(answer.status());      // one word, for the journal
        return Result.REFUSED;
    }

    /** The server's code for why not, after {@link Result#REFUSED}. */
    public String refusal() {
        return refusal;
    }
}
