package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import com.engineeringwithspringboot.showcase.youtube.video.clips.Changes;
import com.engineeringwithspringboot.showcase.youtube.video.support.PollLog;
import java.time.Duration;
import java.util.UUID;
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

    private final UploadRows rows;
    private final Changes changes;
    private final Storage storage;
    private final PollLog poll = new PollLog(log, "looking after uploads");

    Sweeper(UploadRows rows, Changes changes, Storage storage) {
        this.rows = rows;
        this.changes = changes;
        this.storage = storage;
    }

    @Scheduled(fixedDelay = 10_000)
    void sweep() {
        poll.poll(() -> {
            rows.forgetNeverOpened();
            rows.forgetDiscarded();
            rows.silentForADay().forEach(changes::abandon);
            try {
                rows.stuckInFinishing().forEach(upload -> one(upload.id(), () -> finish(upload)));
                rows.toClearAway().forEach(upload -> one(upload.id(), () -> clearAway(upload)));
            } catch (Storage.Away e) {
                // nor will it answer about the others; it has said so in the log
            }
        });
    }

    /** One clip's trouble doesn't keep the others waiting. An outage is everybody's. */
    private void one(UUID id, Runnable work) {
        try {
            work.run();
        } catch (Storage.Away e) {
            throw e;
        } catch (SdkException e) {
            log.warn("clip {}: storage refused ({}); tried again in 10 s", id, e.getMessage());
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
