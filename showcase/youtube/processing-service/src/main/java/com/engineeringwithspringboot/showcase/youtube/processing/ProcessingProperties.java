package com.engineeringwithspringboot.showcase.youtube.processing;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code processing.*} part of processing-service.yaml, which says what each is for. */
@ConfigurationProperties("processing")
public record ProcessingProperties(Temporal temporal, Storage storage, VideoService videoService, Media media) {

    public record Temporal(String address, String namespace, int transcodeSlots, Duration retryPauseMax,
                           Duration giveUpAfter) {
    }

    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey) {

        @Override
        public String toString() {
            return "Storage[" + endpoint + "/" + bucket + " as " + accessKey + "]";
        }
    }

    public record VideoService(URI url, String token, Duration askEvery) {

        @Override
        public String toString() {
            return "VideoService[" + url + "]";
        }
    }

    public record Media(Path workDir, Duration maxClipLength, String ffmpeg, String ffprobe, String prlimit,
                        String choom) {
    }
}
