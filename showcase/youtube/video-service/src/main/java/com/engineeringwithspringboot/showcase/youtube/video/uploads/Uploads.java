package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import com.engineeringwithspringboot.showcase.youtube.video.VideoProperties;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Changes;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clip;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clips;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Status;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.InvalidInput;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused.Code;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

/**
 * Uploads, from announcing a file to "that was all of it". The bytes go from the browser to storage, on addresses signed
 * here, and <b>what has arrived is what storage says</b>: reports may get lost.
 */
@Service
class Uploads {

    /** What storage has of an upload. */
    record State(Upload upload, List<Integer> missing) {
    }

    /** How many parts were reported, of how many. */
    record Reported(int reported, int parts) {
    }

    private static final Logger log = LoggerFactory.getLogger(Uploads.class);
    /** For storage's whole part in finishing: the gateway waits 10 s for the answer. */
    private static final Duration FINISH = Duration.ofSeconds(8);

    /** How long the second of two equal requests waits for the first. */
    private static final Duration OPENED = Duration.ofSeconds(1);
    private static final Duration LOOK_AGAIN = Duration.ofMillis(20);

    private final UploadRows rows;
    private final Changes changes;
    private final Clips clips;
    private final Storage storage;
    private final DataSize mostBytes;

    Uploads(UploadRows rows, Changes changes, Clips clips, Storage storage, VideoProperties properties) {
        this.rows = rows;
        this.changes = changes;
        this.clips = clips;
        this.storage = storage;
        this.mostBytes = properties.upload().maxFileSize();
    }

    /**
     * The row first, then storage's upload: whatever happens in between, the sweep finds it by the row. The same request
     * again, by its {@code key} (null: none), gets what the first one opened, as it is now.
     */
    State open(Person maker, String title, String summary, long sizeBytes, String fingerprint, String key) {
        if (sizeBytes > mostBytes.toBytes()) {
            throw new InvalidInput("sizeBytes", "at most " + words(mostBytes));
        }
        var announced = rows.open(maker.id(), title, summary, sizeBytes, fingerprint, key);
        var id = announced.id();
        if (!announced.isNew()) {
            awaitOpened(maker, id);
            return state(maker, id);
        }
        String uploadId;
        try {
            uploadId = storage.open(id);
        } catch (RuntimeException e) {
            rows.forget(id);
            throw e instanceof Storage.Away ? storageAway() : e;
        }
        if (changes.opened(id, uploadId).isEmpty()) {
            asked(() -> storage.abort(id, uploadId));
            throw storageAway();                       // it took a minute, and the sweep has given up on the row
        }
        var upload = new Upload(id, title, summary, sizeBytes, fingerprint, uploadId);
        return new State(upload, upload.missing(Map.of()));
    }

    /** Opened by another request, which may be waiting for storage this moment. */
    private void awaitOpened(Person maker, UUID id) {
        long until = System.nanoTime() + OPENED.toNanos();
        while (true) {
            var status = rows.status(maker.id(), id).orElseThrow(UploadRows::stillOpening);    // it failed: the key is free
            if (status != Status.OPENING) {
                return;
            }
            if (System.nanoTime() > until) {
                throw UploadRows.stillOpening();
            }
            LockSupport.parkNanos(LOOK_AGAIN.toNanos());
        }
    }

    State state(Person maker, UUID id) {
        var upload = unfinished(maker, id);
        var missing = missing(upload);
        if (missing.size() == upload.parts()) {
            stillUnfinished(maker, id);                // nothing there: or is it because it was finished this moment?
        }
        return new State(upload, missing);
    }

    List<Storage.Address> addresses(Person maker, UUID id, String fingerprint, List<Integer> parts) {
        var upload = unfinished(maker, id);
        if (!upload.fingerprint().equals(fingerprint)) {
            throw new Refused(Code.DIFFERENT_FILE, "this isn't the file that was announced");
        }
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i) > upload.parts()) {
                throw new InvalidInput("parts[" + i + "]", "this upload has " + upload.parts() + " parts");
            }
        }
        return parts.stream().map(part -> storage.address(id, upload.uploadId(), part)).toList();
    }

    /** Notes that a part has arrived, after a look into storage. How many are noted now. */
    Reported report(Person maker, UUID id, int part, String etag) {
        var upload = unfinished(maker, id);
        if (part > upload.parts()) {
            throw new InvalidInput("part", "this upload has " + upload.parts() + " parts");
        }
        var stored = asked(() -> storage.part(id, upload.uploadId(), part)).orElse(null);
        if (!upload.isWhole(part, stored) || !stored.etag().equals(Storage.etag(etag))) {
            stillUnfinished(maker, id);
            throw new Refused(Code.PART_NOT_STORED, "storage hasn't got this part as you describe it; send it again");
        }
        int noted = rows.note(id, part, stored).orElseThrow(() -> whyNotUnfinished(maker, id));
        return new Reported(noted, upload.parts());
    }

    /**
     * "That was all of it." Once the clip is {@code finishing} there is no way back, and every answer is the clip as it is:
     * if storage takes longer than we wait, or doesn't answer any more, the {@link Sweeper} goes on.
     */
    Clip finish(Person maker, UUID id) {
        var started = System.nanoTime();
        var open = rows.touch(maker.id(), id);
        if (open.isEmpty()) {
            return finished(maker, id);
        }
        var upload = open.get();
        var stored = asked(() -> storage.parts(id, upload.uploadId())).orElse(Map.of());
        var missing = upload.missing(stored);
        if (!missing.isEmpty()) {
            if (rows.status(maker.id(), id).filter(status -> status == Status.UNFINISHED).isEmpty()) {
                return finished(maker, id);            // by another request, while we looked
            }
            throw new Refused(Code.PARTS_MISSING, "storage hasn't got every part").with("missing", missing);
        }
        if (changes.finishing(id).isEmpty()) {
            return finished(maker, id);
        }
        try {
            if (storage.finish(id, upload.uploadId(), stored, FINISH.minusNanos(System.nanoTime() - started))) {
                changes.uploaded(id);                  // nothing to change if a run has started already
            }
        } catch (RuntimeException e) {
            log.info("clip {}: storage hasn't put the file together yet ({}); the sweep looks again", id,
                    e.getClass().getSimpleName());
        }
        return finished(maker, id);
    }

    /** Fine a second time. The parts in storage are cleared away by the {@link Sweeper}. */
    void discard(Person maker, UUID id) {
        var status = rows.status(maker.id(), id);
        if (status.equals(Optional.of(Status.UNFINISHED)) && changes.discard(id).isPresent()) {
            return;
        }
        if (rows.status(maker.id(), id).filter(now -> now == Status.DISCARDED).isEmpty()) {
            throw whyNotUnfinished(maker, id);
        }
    }

    private Upload unfinished(Person maker, UUID id) {
        return rows.touch(maker.id(), id).orElseThrow(() -> whyNotUnfinished(maker, id));
    }

    private void stillUnfinished(Person maker, UUID id) {
        if (rows.status(maker.id(), id).filter(status -> status == Status.UNFINISHED).isEmpty()) {
            throw whyNotUnfinished(maker, id);
        }
    }

    private RuntimeException whyNotUnfinished(Person maker, UUID id) {
        return rows.status(maker.id(), id).filter(Status::isShown).isEmpty() ? ClipId.notFound()
                : new Refused(Code.UPLOAD_FINISHED, "this upload was finished; it is a clip now");
    }

    private Clip finished(Person maker, UUID id) {
        return clips.find(id).filter(clip -> clip.maker().equals(maker.id()) && clip.status().isShown())
                .orElseThrow(ClipId::notFound);
    }

    private List<Integer> missing(Upload upload) {
        return upload.missing(asked(() -> storage.parts(upload.id(), upload.uploadId())).orElse(Map.of()));
    }

    private static <T> T asked(Supplier<T> question) {
        try {
            return question.get();
        } catch (Storage.Away e) {
            throw storageAway();
        }
    }

    private static Refused storageAway() {
        return new Refused(Code.STORAGE_UNAVAILABLE, "storage isn't answering; nothing was changed");
    }

    /** 500 MB, 5 GB. */
    private static String words(DataSize size) {
        long gb = size.toGigabytes();
        return DataSize.ofGigabytes(gb).equals(size) && gb > 0 ? gb + " GB" : size.toMegabytes() + " MB";
    }
}
