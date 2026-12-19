package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import com.engineeringwithspringboot.showcase.youtube.video.clips.Changes;
import com.engineeringwithspringboot.showcase.youtube.video.support.DatabaseLog;
import com.engineeringwithspringboot.showcase.youtube.video.support.PollLog;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * Every 10 s, in every instance: finishes what was left half done. Two that look at the same clip ask storage twice and
 * change its status once ({@link Changes}).
 */
@Component
class Sweeper {

    private static final Logger log = LoggerFactory.getLogger(Sweeper.class);
    /** Nobody waits for the answer here. */
    private static final Duration FINISH = Duration.ofMinutes(1);
    private static final int REALLY_AWAY = 3;

    private final UploadRows rows;
    private final Changes changes;
    private final Storage storage;
    private final DatabaseLog database;
    private final PollLog poll = new PollLog(log, "looking after uploads");

    Sweeper(UploadRows rows, Changes changes, Storage storage, DatabaseLog database) {
        this.rows = rows;
        this.changes = changes;
        this.storage = storage;
        this.database = database;
    }

    @Scheduled(fixedDelay = 10_000)
    void sweep() {
        poll.poll(() -> {
            rows.forgetNeverOpened();
            database.answered();
            rows.forgetDiscarded();
            rows.silentForADay().forEach(changes::abandon);
            each(rows.stuckInFinishing(), this::finish);
            each(rows.toClearAway(), this::clearAway);
        });
    }

    /**
     * One clip's trouble doesn't keep the others waiting: the next one is tried, and this one is last the next time. After
     * {@value #REALLY_AWAY} in a row without an answer storage is away for everybody, and has said so in the log.
     */
    private void each(List<Upload> uploads, Consumer<Upload> work) {
        int unanswered = 0;
        for (var upload : uploads) {
            rows.attempted(upload.id());
            try {
                work.accept(upload);
                unanswered = 0;
            } catch (Storage.Away e) {
                if (++unanswered == REALLY_AWAY) {
                    return;
                }
            } catch (SdkException e) {
                unanswered = 0;
                log.warn("clip {}: storage refused ({}); tried again in 10 s", upload.id(), e.getMessage());
            }
        }
    }

    private void finish(Upload upload) {
        var id = upload.id();
        if (storage.hasFile(id)) {
            changes.uploaded(id);
            return;
        }
        var stored = storage.parts(id, upload.uploadId());
        if (stored.isPresent() && upload.missing(stored.get()).isEmpty()) {
            if (storage.finish(id, upload.uploadId(), stored.get(), FINISH)) {
                changes.uploaded(id);
            }
        } else if (rows.finishingForLong(id) && !storage.hasFile(id)) {     // asked again: it may be there by now
            changes.lost(id).ifPresent(lost -> log.warn("clip {}: storage has neither its file nor its parts; discarded", id));
        }
    }

    private void clearAway(Upload upload) {
        storage.abort(upload.id(), upload.uploadId());
        rows.clearedAway(upload.id());
    }
}
