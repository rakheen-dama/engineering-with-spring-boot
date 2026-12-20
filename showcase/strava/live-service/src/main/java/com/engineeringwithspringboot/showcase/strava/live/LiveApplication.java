package com.engineeringwithspringboot.showcase.strava.live;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Friends follow an activity while it goes on. Nothing here is the record of anything: it lives in Redis, expires, and may be
 * lost or away without an activity losing a point.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LiveApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "live-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(LiveApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
