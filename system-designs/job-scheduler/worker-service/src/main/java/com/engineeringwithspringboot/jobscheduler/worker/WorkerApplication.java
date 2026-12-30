package com.engineeringwithspringboot.jobscheduler.worker;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/** Does the runs: takes them off the queues, calls what the task calls, and reports what became of it. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class WorkerApplication {

    /** The config file's name ({@code worker-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "worker-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(WorkerApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }

    @Bean
    @ConditionalOnMissingBean
    WorkerHooks workerHooks() {
        return new WorkerHooks() { };
    }
}
