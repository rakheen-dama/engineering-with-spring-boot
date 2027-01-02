package com.engineeringwithspringboot.showcase.instagram.processing;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** The {@code processing.*} part of processing-service.yaml, which says what each is for. */
@ConfigurationProperties("processing")
public record ProcessingProperties(Temporal temporal, Storage storage, Peer post, Duration askEvery, Limits limits, Media media) {

    public record Temporal(String address, String namespace, int photoSlots, int videoSlots, Duration retryPauseMax,
                           Duration giveUpAfter) {
    }

    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey) {

        @Override
        public String toString() {
            return "Storage[" + endpoint + "/" + bucket + " as " + accessKey + "]";
        }
    }

    /**
     * Another service.
     *
     * @param token this service's caller token there
     */
    public record Peer(URI url, String token) {

        public Peer {
            if (token == null || token.strip().length() < 16 || token.contains("${")) {      // a variable that isn't set stays as it is written
                throw new IllegalStateException(url + " needs a caller token of at least 16 characters; is its variable set?");
            }
        }

        @Override
        public String toString() {
            return "Peer[" + url + "]";
        }
    }

    public record Limits(DataSize photo, DataSize video, Duration videoLength) {
    }

    public record Media(Path workDir, String ffmpeg, String ffprobe, String prlimit, String choom) {
    }
}
