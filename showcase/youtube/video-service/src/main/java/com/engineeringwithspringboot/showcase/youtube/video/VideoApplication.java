package com.engineeringwithspringboot.showcase.youtube.video;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Clips, uploads and positions. Hands out signed addresses, so the bytes go straight to storage and come from the edge, and
 * answers what is asked about a clip. It never calls processing-service: that one asks whether it may start, and reports.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class VideoApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "video-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(VideoApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
