package com.engineeringwithspringboot.showcase.strava.companions.people;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.strava.companions.recording.ActivityIds;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * What somebody did on a day, worked out from their id and the date (contracts/README.md, "History"): the same day always gives
 * the same activity, with the same id, so that saving it a second time adds nothing.
 */
final class History {

    private History() {
    }

    static Optional<Recording> of(Person person, LocalDate day) {
        var digest = ByteBuffer.wrap(md5(person.id() + "|" + day));
        long h = digest.getLong();                                      // unsigned
        long random = digest.getLong();
        if (Long.remainderUnsigned(h, 10) >= 6) {
            return Optional.empty();
        }
        var start = day.atTime(6, 0).toInstant(ZoneOffset.UTC)
                .plus(Duration.ofMinutes(Long.remainderUnsigned(Long.divideUnsigned(h, 10), 600)));
        var length = Duration.ofMinutes(20 + Long.remainderUnsigned(Long.divideUnsigned(h, 6000), 41));
        var recording = new Recording(ActivityIds.at(start.toEpochMilli(), random), person.id(), person.sport(), false, start);
        new Course(person.country(), person.sport(), h).points(start, length).forEach(recording::take);
        recording.press(State.COMPLETE, start.plus(length));
        return Optional.of(recording);
    }

    private static byte[] md5(String text) {
        try {
            return MessageDigest.getInstance("MD5").digest(text.getBytes(UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
