package com.engineeringwithspringboot.uber.location;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Where every driver is now. Millions of writes a second, each worthless a few seconds later: nothing here is the
 * record of anything, and if all of it is lost the next pings bring it back.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class LocationApplication {

    /** The config file's name ({@code location-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "location-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(LocationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (when a driver was last seen). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
