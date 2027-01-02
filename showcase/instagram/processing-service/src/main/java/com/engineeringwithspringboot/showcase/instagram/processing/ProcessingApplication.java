package com.engineeringwithspringboot.showcase.instagram.processing;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OwnSecrets;
import java.security.Security;
import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Makes what people see from what was uploaded: a Temporal workflow per draft, ffmpeg for the work. It opens strangers' files and
 * uses all the CPU it gets, so it is on its own: none of that may touch reading.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ProcessingApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "processing-service";

    public static void main(String[] args) {
        OwnSecrets.keep();
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        System.setProperty("networkaddress.cache.ttl", "1");              // the same for gRPC, which remembers by itself
        new SpringApplicationBuilder(ProcessingApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
