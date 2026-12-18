package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService.Waiting;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Away;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Refused;
import io.temporal.failure.ApplicationFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks video-service for clips that nobody seems to be working on, and starts them as an event would. So a clip whose event
 * was lost, or whose run was, is found within two minutes; one that is under way has a run, and nothing happens.
 */
@Component
class WaitingClips {

    private static final Logger log = LoggerFactory.getLogger(WaitingClips.class);

    /** So many failures in a row aren't about the clips: the next round is soon enough. */
    private static final int AWAY = 3;

    private final VideoService videoService;
    private final Runs runs;

    WaitingClips(VideoService videoService, Runs runs) {
        this.videoService = videoService;
        this.runs = runs;
    }

    @Scheduled(initialDelayString = "${processing.video-service.ask-every}",
            fixedDelayString = "${processing.video-service.ask-every}")
    void start() {
        String after = null;
        int failedInARow = 0;
        while (true) {
            VideoService.Page page;
            try {
                page = videoService.waiting(after);
            } catch (Away | ApplicationFailure e) {
                return;                          // the log has a line about it
            }
            for (var clip : page.items()) {
                failedInARow = started(clip) ? 0 : failedInARow + 1;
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
    private boolean started(Waiting clip) {
        try {
            if (runs.start(clip.clipId(), clip.uploadedAt(), null)) {
                log.info("clip {}: nobody had announced it", clip.clipId());
            }
            return true;
        } catch (Refused e) {
            return false;                        // Temporal, and the log has a line about it
        } catch (RuntimeException e) {
            log.warn("clip {} couldn't be started: {}", clip.clipId(), e.toString());
            return false;
        }
    }
}
