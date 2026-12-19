package com.engineeringwithspringboot.showcase.youtube.video.support;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * A thread for each scheduled job. With virtual threads on, Spring Boot would run them all on one, and while storage takes
 * a minute to put a file together no position would be saved.
 */
@Configuration(proxyBeanMethods = false)
class Jobs {

    private static final int JOBS = 4;       // Sweeper, Retention, Flusher, Reopener

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(JOBS);
        scheduler.setThreadNamePrefix("job-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(10);
        return scheduler;
    }
}
