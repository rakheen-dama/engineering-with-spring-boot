package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService;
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

    private final VideoService videoService;
    private final Runs runs;

    WaitingClips(VideoService videoService, Runs runs) {
        this.videoService = videoService;
        this.runs = runs;
    }

    @Scheduled(initialDelayString = "${processing.video-service.ask-every}",
            fixedDelayString = "${processing.video-service.ask-every}")
    void start() {
        try {
            for (var clip : videoService.waiting()) {
                if (runs.start(clip.clipId(), clip.uploadedAt(), null)) {
                    log.info("clip {}: nobody had announced it", clip.clipId());
                }
            }
        } catch (Away | Refused | ApplicationFailure e) {
            // it is asked again soon, and the log has a line about who isn't answering
        }
    }
}
