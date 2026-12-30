package com.engineeringwithspringboot.jobscheduler.schedule;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Owns the jobs and their runs: everything about <em>when</em>. Two roles in one codebase, because both work on the
 * same tables ({@code schedule.roles}): {@code api} takes jobs and answers how they are doing, {@code watcher} hands
 * the runs that are due over to the workers and writes down what became of them. compose.yaml runs a container of each.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ScheduleApplication {

    /** The config file's name ({@code schedule-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "schedule-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(ScheduleApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
