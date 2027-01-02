package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.stores.StoreWatch;
import com.engineeringwithspringboot.showcase.instagram.post.stores.Tables;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every 10 s, in every instance: goes on with what was left half done (contracts/drafts.md, "The sweep"). Two that look at the same draft
 * ask storage twice and move it once ({@link DraftTable}).
 */
@Component
class Sweep {

    private static final Logger log = LoggerFactory.getLogger(Sweep.class);

    private static final Duration FINISHING = Duration.ofSeconds(10);
    private static final Duration GIVE_UP = Duration.ofMinutes(1);
    private static final Duration OPENING = Duration.ofMinutes(1);
    private static final Duration ABANDONED = Duration.ofHours(24);
    /** Nobody waits for the answer here. */
    private static final Duration STORAGE_FINISHES = Duration.ofMinutes(1);
    private static final int AT_MOST = 1_000;
    /** Longer than one draft can take. */
    private static final Duration WAITED_IN_VAIN = Duration.ofMinutes(2);
    static final String GAVE_UP = "gave-up";
    static final String GAVE_UP_TEXT = "Something on our side kept going wrong with this file. Please post it again.";

    private final DraftTable drafts;
    private final Storage storage;
    private final InstantSource clock;
    private final Tables tables;

    Sweep(DraftTable drafts, Storage storage, InstantSource clock, Tables tables) {
        this.drafts = drafts;
        this.storage = storage;
        this.clock = clock;
        this.tables = tables;
    }

    @Scheduled(fixedDelay = 10_000)
    void sweep() {
        if (!tables.there()) {
            return;
        }
        each(Status.OPENING, OPENING, drafts::neverOpened);
        each(Status.UPLOADING, ABANDONED, drafts::abandon);
        each(Status.FINISHING, FINISHING, this::finish);
        each(Status.DISCARDED, Duration.ZERO, this::clearAway);
    }

    /**
     * One draft's trouble isn't the others': the next one is tried. Only when {@link #WAITED_IN_VAIN} has gone by without an answer is the
     * rest left for the next time; in any order, so that they aren't always the same ones.
     */
    private void each(Status status, Duration unchanged, Consumer<Draft> work) {
        List<Draft> some;
        try {
            some = new ArrayList<>(drafts.unchanged(status, clock.instant().minus(unchanged), null, AT_MOST));
        } catch (RuntimeException e) {
            say("looking for drafts in " + status.key(), e);
            return;
        }
        Collections.shuffle(some);
        long inVain = 0;
        for (var draft : some) {
            long began = System.nanoTime();
            try {
                work.accept(draft);
            } catch (RuntimeException e) {
                say("draft " + draft.id(), e);
                inVain += isAway(e) ? System.nanoTime() - began : 0;
                if (inVain > WAITED_IN_VAIN.toNanos()) {
                    return;
                }
            }
        }
    }

    private static boolean isAway(RuntimeException e) {
        return e instanceof Storage.Away || StoreWatch.away(e);
    }

    /** A store that is away has said so itself. */
    private static void say(String what, RuntimeException e) {
        if (!isAway(e)) {
            log.warn("{}: failed ({}); tried again in 10 s", what, e.toString());
        }
    }

    private void finish(Draft draft) {
        var id = draft.id();
        if (storage.hasFile(id)) {
            drafts.uploaded(id);
            return;
        }
        var stored = storage.parts(id, draft.uploadId());
        if (stored.isPresent() && Parts.missing(draft, stored.get()).isEmpty()) {
            if (storage.finish(id, draft.uploadId(), stored.get(), STORAGE_FINISHES)) {
                drafts.uploaded(id);
            }
        } else if (draft.changedAt().isBefore(clock.instant().minus(GIVE_UP))) {
            giveUp(draft);
        }
    }

    /** The parts go first: nobody looks after a refused draft's. And the file may be there by now. */
    private void giveUp(Draft draft) {
        storage.abort(draft.id(), draft.uploadId());
        if (storage.hasFile(draft.id())) {
            drafts.uploaded(draft.id());
        } else if (drafts.giveUp(draft, GAVE_UP, GAVE_UP_TEXT).isPresent()) {
            log.warn("draft {}: storage has neither its file nor all of its parts; refused", draft.id());
        }
    }

    private void clearAway(Draft draft) {
        storage.abort(draft.id(), draft.uploadId());
        drafts.partsAreGone(draft.id());
    }
}
