package com.engineeringwithspringboot.showcase.youtube.video;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** The {@code video.*} part of video-service.yaml, which says what each is for. */
@ConfigurationProperties("video")
public record VideoProperties(Storage storage, Upload upload, Watch watch) {

    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey) {

        @Override
        public String toString() {
            return "Storage[" + endpoint + "/" + bucket + " as " + accessKey + "]";
        }
    }

    public record Upload(URI baseUrl, DataSize maxFileSize, Duration maxClipLength) {
    }

    public record Watch(URI baseUrl, String secret) {

        @Override
        public String toString() {
            return "Watch[" + baseUrl + "]";
        }
    }
}
