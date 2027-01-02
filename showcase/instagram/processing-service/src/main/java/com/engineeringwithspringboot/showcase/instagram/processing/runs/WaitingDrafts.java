package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.PostService;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PostService.Waiting;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused;
import io.temporal.failure.ApplicationFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks post-service for drafts that nobody seems to be working on, and starts them as an event would (contracts/drafts.md, "When
 * storage's event gets lost"). One that is under way has a run, and nothing happens.
 */
@Component
class WaitingDrafts {

    private static final Logger log = LoggerFactory.getLogger(WaitingDrafts.class);

    /** So many failures in a row aren't about the drafts: the next round is soon enough. */
    private static final int AWAY = 3;

    private final PostService postService;
    private final Runs runs;

    WaitingDrafts(PostService postService, Runs runs) {
        this.postService = postService;
        this.runs = runs;
    }

    @Scheduled(initialDelayString = "${processing.ask-every}", fixedDelayString = "${processing.ask-every}")
    void start() {
        String after = null;
        int failedInARow = 0;
        while (true) {
            PostService.Page page;
            try {
                page = postService.waiting(after);
            } catch (Away | ApplicationFailure e) {
                return;                          // the log has a line about it
            }
            for (var draft : page.items()) {
                failedInARow = started(draft) ? 0 : failedInARow + 1;
                if (failedInARow == AWAY) {
                    return;
                }
            }
            if (page.next() == null || page.next().equals(after)) {
                return;
            }
            after = page.next();
        }
    }

    /** One that can't be started must not hide those behind it. */
    private boolean started(Waiting draft) {
        try {
            if (runs.start(draft.draftId(), draft.uploadedAt(), null)) {
                log.info("draft {}: nobody had announced it", draft.draftId());
            }
            return true;
        } catch (Refused e) {
            return false;                        // Temporal, and the log has a line about it
        } catch (RuntimeException e) {
            log.warn("draft {} couldn't be started: {}", draft.draftId(), e.toString());
            return false;
        }
    }
}
