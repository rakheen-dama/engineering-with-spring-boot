package com.engineeringwithspringboot.jobscheduler.outside;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** Not part of the system: a stand-in for the mail, payout and report systems that the jobs call. */
@SpringBootApplication
public class OutsideApplication {

    /** The config file's name ({@code outside.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "outside";

    public static void main(String[] args) {
        new SpringApplicationBuilder(OutsideApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
