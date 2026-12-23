package com.engineeringwithspringboot.realtimeupdates.ownership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.realtimeupdates.RealTimeIntegrationTest;
import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;

/**
 * An instance that has left stays gone. Cancelling the heartbeat doesn't stop a beat that is
 * already under way; if it wrote after the removal, the others would send clients to a stopped
 * instance until the entry's ttl ran out.
 */
@RealTimeIntegrationTest
class MembershipTest {

    private static final String SELF = "http://localhost:1";

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    RealTimeProperties properties;

    @AfterEach
    void removeSelf() {
        redis.opsForZSet().remove(Membership.KEY, SELF);
    }

    @Test
    void aHeartbeatThatRunsAfterLeavingDoesNotRejoin() {
        var scheduler = mock(TaskScheduler.class);
        var started = mock(WebServerInitializedEvent.class, RETURNS_DEEP_STUBS);
        when(started.getWebServer().getPort()).thenReturn(1);
        var membership = new Membership(redis, scheduler, properties);

        membership.join(started);
        var beat = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleAtFixedRate(beat.capture(), any(Duration.class));
        assertThat(redis.opsForZSet().score(Membership.KEY, SELF)).as("score after joining").isNotNull();

        membership.leave();
        beat.getValue().run(); // the beat that was already under way

        assertThat(redis.opsForZSet().score(Membership.KEY, SELF)).as("score after leaving").isNull();
    }
}
