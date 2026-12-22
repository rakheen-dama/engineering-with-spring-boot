package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * A thread for each scheduled job. With virtual threads on, Spring Boot would run them all on one, and while a month is
 * archived no event would be sent.
 */
@Configuration(proxyBeanMethods = false)
class Jobs {

    private static final int JOBS = 4;       // OutboxRelay, Topics, ArchiveJob, UploadSweep

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(JOBS);
        scheduler.setThreadNamePrefix("job-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(10);
        return scheduler;
    }

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
