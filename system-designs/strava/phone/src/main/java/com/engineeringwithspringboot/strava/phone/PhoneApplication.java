package com.engineeringwithspringboot.strava.phone;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The athletes' phones. In this design the phone does most of the work: it records, keeps its own copy safe, and
 * decides when to talk to the server. So the app is real code here (recording, journal, sync, playback), and this
 * service is many phones in one process, with an API to press their buttons, cut their network and pull their battery.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class PhoneApplication {

    /** The config file's name ({@code phone.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "phone";

    public static void main(String[] args) {
        new SpringApplicationBuilder(PhoneApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
