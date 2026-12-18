package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Fact;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** How the change stream is doing: what the loop saw last, and the slot as it is now. Never waits for Kafka Connect. */
@Component
public class ChangeStreamState {

    /**
     * @param state        {@code starting} (never streamed yet), {@code streaming} or {@code down}
     * @param waitingBytes WAL the slot holds for the stream; null without a slot
     */
    public record View(String state, Long waitingBytes, Instant checkedAt, List<Fact> facts) {
    }

    private final ChangeStream stream;
    private final ReplicationSlot slot;

    ChangeStreamState(ChangeStream stream, ReplicationSlot slot) {
        this.stream = stream;
        this.slot = slot;
    }

    public View now() {
        var seen = stream.seen();
        var found = slot.now().orElse(null);
        var waiting = found == null ? null : found.waitingBytes();
        var checkedAt = seen == null ? Instant.now() : seen.at();
        var problem = seen != null && seen.problem() != null ? seen.problem()
                : found == null || !found.active() ? "nobody reads the replication slot" : null;
        if (problem == null) {
            return new View("streaming", waiting, checkedAt,
                    List.of(new Fact("stream-streaming", "change stream running: " + size(waiting) + " waiting")));
        }
        boolean starting = !stream.started() && found == null;
        return new View(starting ? "starting" : "down", waiting, checkedAt,
                List.of(new Fact("stream-behind", "change stream behind: " + problem
                        + (waiting == null ? "" : ", " + size(waiting) + " waiting"))));
    }

    static String size(long bytes) {
        return bytes < 1_000 ? bytes + " bytes"
                : bytes < 1_000_000 ? String.format(Locale.ROOT, "%.1f kB", bytes / 1e3)
                : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}
