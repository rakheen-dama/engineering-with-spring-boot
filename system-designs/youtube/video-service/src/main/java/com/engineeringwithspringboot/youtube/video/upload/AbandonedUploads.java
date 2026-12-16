package com.engineeringwithspringboot.youtube.video.upload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the abandoned-upload sweep (the stand-in for an S3 lifecycle rule, AbortIncompleteMultipartUpload). */
@Component
class AbandonedUploads {

    private static final Logger log = LoggerFactory.getLogger(AbandonedUploads.class);

    private final Uploads uploads;

    AbandonedUploads(Uploads uploads) {
        this.uploads = uploads;
    }

    @Scheduled(fixedDelayString = "${video.upload.sweep-every}")
    void sweep() {
        int abandoned = uploads.abandonStale();
        if (abandoned > 0) {
            log.info("Aborted {} abandoned upload(s)", abandoned);
        }
    }
}
