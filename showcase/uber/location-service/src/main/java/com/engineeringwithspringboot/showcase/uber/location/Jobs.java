package com.engineeringwithspringboot.showcase.uber.location;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * A thread for each scheduled job. With virtual threads on, Spring Boot would run them all on one, and while one of them waits
 * for Kafka nobody would look for Redis.
 */
@Configuration(proxyBeanMethods = false)
class Jobs {

    private static final int JOBS = 2;       // RedisServers, Topics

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
