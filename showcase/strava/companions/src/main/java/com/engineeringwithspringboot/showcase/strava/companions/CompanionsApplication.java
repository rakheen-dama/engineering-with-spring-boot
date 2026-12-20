package com.engineeringwithspringboot.showcase.strava.companions;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * NOT part of Fellmark: the phones of the other athletes, so that there is somebody to follow. Like any phone it knows the
 * public API and nothing else. It also introduces the people of the demo and gives them ten days of history.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class CompanionsApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "companions";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(CompanionsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
