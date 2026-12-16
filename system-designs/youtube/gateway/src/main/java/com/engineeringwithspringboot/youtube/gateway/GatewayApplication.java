package com.engineeringwithspringboot.youtube.gateway;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** The system's entry point: routes the public API (and the demo page) to video-service. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GatewayApplication {

    /** The config file's name ({@code gateway.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "gateway";

    public static void main(String[] args) {
        new SpringApplicationBuilder(GatewayApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
