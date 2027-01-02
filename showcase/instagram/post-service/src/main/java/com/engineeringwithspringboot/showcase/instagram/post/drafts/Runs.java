package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.stores.Conflicts;
import com.engineeringwithspringboot.showcase.instagram.post.support.InvalidInput;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** What a run of processing asks and reports about a draft, but for "ready" ({@link DraftToPost}). Every call may be repeated. */
@Service
class Runs {

    /** {@code draft} if the run may begin, else {@code why} not. */
    record MayStart(Draft draft, String why) {
    }

    /** {@code next}: where the next page starts, or null. */
    record Waiting(List<Draft> items, String next) {
    }

    private static final Duration UNCHANGED = Duration.ofMinutes(1);
    private static final int PAGE = 100;
    private static final String ROW = "-|[0-9]{1,15}_[0-9a-f-]{36}";
    private static final Pattern AFTER = Pattern.compile("(" + ROW + ")\\.(" + ROW + ")");

    private final DraftTable drafts;
    private final InstantSource clock;

    Runs(DraftTable drafts, InstantSource clock) {
        this.drafts = drafts;
        this.clock = clock;
    }

    /** Each run is counted once, however often it asks. */
    MayStart start(String id, String run) {
        return Conflicts.again(() -> {
            var begun = drafts.start(id, run);
            if (begun.isPresent()) {
                return Optional.of(new MayStart(begun.get(), null));
            }
            var draft = drafts.find(id).orElse(null);
            return switch (draft == null ? Status.DISCARDED : draft.status()) {
                case POSTED -> Optional.of(new MayStart(null, "already-posted"));
                case REFUSED -> Optional.of(new MayStart(null, "already-refused"));
                case DISCARDED -> Optional.of(new MayStart(null, "unknown-draft"));
                case OPENING, UPLOADING -> throw no(draft);
                case PROCESSING -> draft.runIds().contains(run) ? Optional.of(new MayStart(draft, null)) : Optional.empty();
                case FINISHING, UPLOADED -> Optional.empty();           // it has moved between the two looks: again
            };
        });
    }

    /** The first reason stays. */
    void refuse(String id, String reason, String text) {
        if (drafts.refuse(id, reason, text).isEmpty()) {
            var draft = drafts.find(id).orElseThrow(() -> new Refused(Code.NOT_FOUND));
            if (draft.status() != Status.REFUSED) {
                throw no(draft);
            }
        }
    }

    /** What to tell a run that wants to close a draft that isn't being processed. */
    static Refused no(Draft draft) {
        boolean closed = switch (draft.status()) {
            case POSTED, REFUSED, DISCARDED -> true;
            default -> false;
        };
        return new Refused(closed ? Code.DRAFT_CLOSED : Code.DRAFT_NOT_UPLOADED).with("draftStatus", draft.status().key());
    }

    /** Uploaded or in processing, and unchanged for a minute: the longest first, from both of the index's lists. */
    Waiting waiting(String after) {
        var now = clock.instant();
        var uploaded = new Side(Status.UPLOADED, now, after == null ? null : position(after, 1, now));
        var processing = new Side(Status.PROCESSING, now, after == null ? null : position(after, 2, now));
        var page = new ArrayList<Draft>();
        while (page.size() < PAGE && (uploaded.hasNext() || processing.hasNext())) {
            boolean first = !processing.hasNext() || uploaded.hasNext() && !uploaded.peek().changedAt().isAfter(processing.peek().changedAt());
            page.add((first ? uploaded : processing).next());
        }
        return new Waiting(page, uploaded.hasNext() || processing.hasNext() ? uploaded.reached() + "." + processing.reached() : null);
    }

    /** One of the two lists, one draft more of it than a page can take. */
    private final class Side {

        private final List<Draft> drafts;
        private DraftTable.Position reached;
        private int i;

        Side(Status status, Instant now, DraftTable.Position after) {
            var before = now.minus(UNCHANGED);
            // A place at or after the end, given out by an instance whose clock is ahead: DynamoDB refuses it, and there is nothing after it.
            this.drafts = after != null && after.changedAt() >= before.toEpochMilli() ? List.of()
                    : Runs.this.drafts.unchanged(status, before, after, PAGE + 1);
            this.reached = after;
        }

        boolean hasNext() {
            return i < drafts.size();
        }

        Draft peek() {
            return drafts.get(i);
        }

        Draft next() {
            var draft = drafts.get(i++);
            reached = new DraftTable.Position(draft.changedAt().toEpochMilli(), draft.id());
            return draft;
        }

        String reached() {
            return reached == null ? "-" : reached.changedAt() + "_" + reached.draftId();
        }
    }

    private static DraftTable.Position position(String after, int side, Instant now) {
        var both = AFTER.matcher(after);
        if (!both.matches()) {
            throw new InvalidInput("after", "is not a place in this list");
        }
        var row = both.group(side);
        if (row.equals("-")) {
            return null;
        }
        long changedAt = Long.parseLong(row.substring(0, row.indexOf('_')));
        if (changedAt > now.toEpochMilli()) {                // never given out: said so, rather than passing over drafts that wait
            throw new InvalidInput("after", "is not a place in this list");
        }
        return new DraftTable.Position(changedAt, row.substring(row.indexOf('_') + 1));
    }
}
