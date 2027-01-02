package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.InvalidInput;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

/**
 * Uploads, from announcing a file to "that was all of it" (contracts/drafts.md). The bytes go from the browser to storage, on addresses
 * signed here, and <b>what has arrived is what storage says</b>: reports may get lost.
 */
@Service
class Uploads {

    static final int MOST_UNFINISHED = 10;

    record File(Kind kind, String caption, long sizeBytes, String fingerprint) {

        boolean isOf(Draft draft) {
            return equals(new File(draft.kind(), draft.caption(), draft.sizeBytes(), draft.fingerprint()));
        }
    }

    /** {@code isNew}: this request has opened it. */
    record Announced(Draft draft, boolean isNew) {
    }

    /** What storage has of an upload. */
    record State(Draft draft, List<Integer> missing) {
    }

    private static final Logger log = LoggerFactory.getLogger(Uploads.class);
    /** For storage's whole part in finishing: the gateway waits 10 s for the answer. */
    private static final Duration FINISH = Duration.ofSeconds(8);
    private static final Duration AT_LEAST = Duration.ofSeconds(1);
    /** How long the second of two equal requests waits for the first. */
    private static final Duration OPENED = Duration.ofSeconds(1);
    private static final Duration LOOK_AGAIN = Duration.ofMillis(25);

    private final DraftTable drafts;
    private final Storage storage;
    private final PostProperties.Limits limits;

    Uploads(DraftTable drafts, Storage storage, PostProperties properties) {
        this.drafts = drafts;
        this.storage = storage;
        this.limits = properties.limits();
    }

    /** The draft first, then storage's upload: whatever happens in between, the same request or the sweep finds it by the draft. */
    Announced announce(String owner, String key, File file) {
        var most = file.kind() == Kind.PHOTO ? limits.photo() : limits.video();
        if (file.sizeBytes() > most.toBytes()) {
            throw new InvalidInput("sizeBytes", "at most " + words(most));
        }
        var id = DraftId.of(owner, key);
        if (drafts.unfinished(owner, id) >= MOST_UNFINISHED && drafts.find(id).isEmpty()) {
            throw new Refused(Code.TOO_MANY_DRAFTS);
        }
        if (!drafts.announce(id, owner, file.kind(), file.caption(), file.sizeBytes(), file.fingerprint())) {
            var earlier = earlier(id, file);
            if (earlier.status() != Status.OPENING) {
                return new Announced(shown(earlier), false);
            }
        }
        return open(id);
    }

    /** What the same request made before. Still {@code opening} after a while: whoever made it has died. */
    private Draft earlier(String id, File file) {
        long until = System.nanoTime() + OPENED.toNanos();
        while (true) {
            var draft = drafts.find(id).orElseThrow(Uploads::swept);
            if (!file.isOf(draft)) {
                throw new InvalidInput("Idempotency-Key", "was used for another file, kind or caption");
            }
            if (draft.status() != Status.OPENING || System.nanoTime() - until > 0) {
                return draft;
            }
            LockSupport.parkNanos(LOOK_AGAIN.toNanos());
        }
    }

    private Announced open(String id) {
        var uploadId = asked(() -> storage.open(id));
        var opened = drafts.opened(id, uploadId);
        if (opened.isPresent()) {
            return new Announced(opened.get(), true);
        }
        var now = drafts.find(id).orElse(null);
        if (now != null && uploadId.equals(now.uploadId())) {
            return new Announced(shown(now), true);          // it was us: the first answer was late, and the client asked again by itself
        }
        try {
            storage.abort(id, uploadId);                     // somebody else opened it too, and was quicker
        } catch (Storage.Away e) {
            log.warn("draft {}: a second upload stays open in storage", id);
        }
        if (now == null) {
            throw swept();
        }
        return new Announced(shown(now), false);
    }

    State state(String owner, String id) {
        var draft = uploading(owner, id);
        var missing = missing(draft);
        if (missing.size() == draft.parts()) {
            uploading(owner, id);                            // nothing there: or is it because it was finished this moment?
        }
        return new State(draft, missing);
    }

    List<Storage.Address> addresses(String owner, String id, String fingerprint, List<Integer> parts) {
        var draft = uploading(owner, id);
        if (!draft.fingerprint().equals(fingerprint)) {
            throw new Refused(Code.DIFFERENT_FILE);
        }
        for (int i = 0; i < parts.size(); i++) {
            check("parts[" + i + "]", parts.get(i), draft);
        }
        drafts.touch(id).orElseThrow(() -> whyNotUploading(owner, id));
        return parts.stream().map(part -> storage.address(draft, part)).toList();
    }

    /** Notes that a part has arrived, after a look into storage. */
    Draft report(String owner, String id, int part, String etag) {
        var draft = uploading(owner, id);
        check("part", part, draft);
        var stored = asked(() -> storage.part(id, draft.uploadId(), part)).orElse(null);
        if (!Parts.isWhole(draft, part, stored) || !stored.etag().equals(Storage.etag(etag))) {
            uploading(owner, id);
            throw new Refused(Code.PART_NOT_STORED);
        }
        return drafts.report(id, part).orElseThrow(() -> whyNotUploading(owner, id));
    }

    /**
     * "That was all of it." Once the draft is {@code finishing} there is no way back, and every answer is the draft as it is. That move
     * comes before storage is told, so storage's event never finds an {@code uploading} draft. If storage takes longer than we wait, or this
     * service dies here, the {@link Sweep} goes on.
     */
    Draft finish(String owner, String id) {
        var started = System.nanoTime();
        var draft = find(owner, id);
        if (draft.status() != Status.UPLOADING) {
            return draft;
        }
        var stored = asked(() -> storage.parts(id, draft.uploadId())).orElse(Map.of());
        var missing = Parts.missing(draft, stored);
        if (!missing.isEmpty()) {
            var now = find(owner, id);
            if (now.status() != Status.UPLOADING) {
                return now;                                  // finished by another request, while we looked
            }
            throw new Refused(Code.PARTS_MISSING).with("missing", missing);
        }
        if (drafts.finishing(id).isPresent()) {
            var left = FINISH.minusNanos(System.nanoTime() - started);
            try {
                if (storage.finish(id, draft.uploadId(), stored, left.compareTo(AT_LEAST) < 0 ? AT_LEAST : left)) {
                    drafts.uploaded(id);                     // nothing to change if a run has started already
                }
            } catch (RuntimeException e) {
                log.info("draft {}: storage hasn't put the file together yet ({}); the sweep looks again", id, e.getClass().getSimpleName());
            }
        }
        return find(owner, id);
    }

    /** Fine a second time. Its parts are cleared away by the {@link Sweep}, so storage isn't needed. */
    void discard(String owner, String id) {
        var draft = drafts.find(id).filter(d -> d.owner().equals(owner) && d.status() != Status.OPENING).orElseThrow(Uploads::nothing);
        if (draft.status() == Status.DISCARDED || drafts.discard(id).isPresent()) {
            return;
        }
        if (drafts.find(id).orElseThrow(Uploads::nothing).status() != Status.DISCARDED) {
            throw new Refused(Code.DRAFT_FINISHED);
        }
    }

    /** Its owner's draft; to anybody else there is none. */
    Draft find(String owner, String id) {
        return drafts.find(id).filter(draft -> draft.owner().equals(owner)).map(Uploads::shown).orElseThrow(Uploads::nothing);
    }

    private Draft uploading(String owner, String id) {
        var draft = find(owner, id);
        if (draft.status() != Status.UPLOADING) {
            throw new Refused(Code.DRAFT_FINISHED);
        }
        if (drafts.isTooOld(draft)) {                        // without this, signs of life would keep it for ever, where nobody sees it
            drafts.discard(id);
            throw whyNotUploading(owner, id);
        }
        return draft;
    }

    private RuntimeException whyNotUploading(String owner, String id) {
        find(owner, id);
        return new Refused(Code.DRAFT_FINISHED);
    }

    private static Draft shown(Draft draft) {
        if (!draft.status().isShown()) {
            throw nothing();
        }
        return draft;
    }

    private List<Integer> missing(Draft draft) {
        return Parts.missing(draft, asked(() -> storage.parts(draft.id(), draft.uploadId())).orElse(Map.of()));
    }

    private static void check(String field, int part, Draft draft) {
        if (part > draft.parts()) {
            throw new InvalidInput(field, "this upload has " + draft.parts() + " parts");
        }
    }

    private static <T> T asked(Supplier<T> question) {
        try {
            return question.get();
        } catch (Storage.Away e) {
            throw new Refused(Code.STORAGE_UNAVAILABLE);
        }
    }

    private static Refused nothing() {
        return new Refused(Code.NOT_FOUND);
    }

    /** The sweep has just removed it, after a minute in {@code opening}: the same request again makes a new one. */
    private static Refused swept() {
        return new Refused(Code.BUSY);
    }

    /** 8 MB, 4 GB. */
    private static String words(DataSize size) {
        long gb = size.toGigabytes();
        return gb > 0 && DataSize.ofGigabytes(gb).equals(size) ? gb + " GB" : size.toMegabytes() + " MB";
    }
}
