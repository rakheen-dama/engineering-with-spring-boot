package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/** Makes a {@link Change} of a record. One that can't be read is passed over: the last good figures are better than none. */
@Component
class ChangeReader {

    private static final Logger log = LoggerFactory.getLogger(ChangeReader.class);
    private static final long QUIET = TimeUnit.MINUTES.toNanos(1);

    private final SnapshotJson json;
    private long saidAt = System.nanoTime() - QUIET - 1;

    ChangeReader(SnapshotJson json) {
        this.json = json;
    }

    /** Empty: not for us, or not readable. The log says where it is, never what is in it. */
    Optional<Change> read(ConsumerRecord<String, String> record) {
        var type = record.key() == null ? null : type(record.key());
        if (type == null) {
            return Optional.empty();
        }
        try {
            var header = record.headers().lastHeader("revision");
            long revision = Long.parseLong(new String(header.value(), StandardCharsets.UTF_8));
            if (record.value() != null && json.read(record.value(), type).revision() != revision) {
                throw new IllegalArgumentException("two revisions");
            }
            return Optional.of(new Change(record.key(), revision, record.value()));
        } catch (JacksonException | IllegalArgumentException | NullPointerException e) {
            if (System.nanoTime() - saidAt > QUIET) {
                saidAt = System.nanoTime();
                log.error("{}-{} offset {} can't be read and is passed over ({}); the next minute's aren't mentioned", record.topic(),
                        record.partition(), record.offset(), e.getClass().getSimpleName());
            }
            return Optional.empty();
        }
    }

    private static Class<? extends Snapshot> type(String key) {
        if (key.startsWith(Change.BOARD)) {
            return Snapshot.Board.class;
        }
        if (key.startsWith("sheet:")) {
            return Snapshot.Sheet.class;
        }
        return switch (key) {
            case "sheets" -> Snapshot.Sheets.class;
            case "counting" -> Snapshot.Counting.class;
            default -> null;
        };
    }
}
