package com.engineeringwithspringboot.showcase.instagram.post.support;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** A thread for each scheduled job. With virtual threads on, Spring Boot would run them all on one: a sweep that waits for storage would hold up the others. */
@Configuration(proxyBeanMethods = false)
class Jobs {

    private static final int JOBS = 3;       // Tables, Sweep, PostCache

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
