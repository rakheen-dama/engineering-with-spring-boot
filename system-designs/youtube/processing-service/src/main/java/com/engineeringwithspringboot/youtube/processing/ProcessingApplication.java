package com.engineeringwithspringboot.youtube.processing;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Video processing: when storage announces a finished upload, runs a Temporal workflow that probes the file, splits
 * it into segments, transcodes every segment into every rung of the bitrate ladder in parallel (ffmpeg), writes the
 * HLS playlists and tells video-service the video is ready. CPU-bound and scaled by uploads, not views; a backlog
 * or an ffmpeg crash here never slows a viewer down. The orchestration and the transcode workers run in this one
 * service (more instances, more workers): nothing else differs between them.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ProcessingApplication {

    /** The config file's name ({@code processing-service.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "processing-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(ProcessingApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
