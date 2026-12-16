package com.engineeringwithspringboot.youtube.video;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Video metadata: creates videos, hands out presigned upload URLs (the bytes go straight to object storage), records
 * which parts arrived, and answers viewers with a video's status and where to stream it from. Reads dominate (100M
 * views a day against 1M uploads), every one a point lookup by id: kept apart from processing so that a transcoding
 * backlog never slows a viewer down.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class VideoApplication {

    /** The config file's name ({@code video-service.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "video-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(VideoApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
