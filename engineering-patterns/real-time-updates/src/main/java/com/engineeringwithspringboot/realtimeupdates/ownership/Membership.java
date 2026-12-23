package com.engineeringwithspringboot.realtimeupdates.ownership;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;

/**
 * Which instances are up. Each one writes its address into a Redis sorted set every
 * {@code realtime.membership.interval}, scored with "valid until now + ttl", and reads back the
 * addresses whose score is still in the future. This is the job the lesson gives to ZooKeeper or
 * etcd (with ephemeral nodes and watches instead of polling); Redis keeps this module's
 * infrastructure small. Views on different instances can disagree for up to one interval.
 */
class Membership {

    static final String KEY = "realtime:members";

    private final StringRedisTemplate redis;
    private final TaskScheduler scheduler;
    private final RealTimeProperties.Membership settings;
    private final List<Runnable> onChange = new CopyOnWriteArrayList<>();
    private volatile String self;
    private volatile List<String> members = List.of();
    private volatile ScheduledFuture<?> heartbeat;
    private boolean left;

    Membership(StringRedisTemplate redis, TaskScheduler scheduler, RealTimeProperties properties) {
        this.redis = redis;
        this.scheduler = scheduler;
        this.settings = properties.membership();
    }

    @EventListener
    void join(WebServerInitializedEvent event) {
        self = "http://localhost:" + event.getWebServer().getPort();
        beat();
        heartbeat = scheduler.scheduleAtFixedRate(this::beat, settings.interval());
    }

    /**
     * Leave before streams are ended (LocalSubscribers). The others only notice at their next
     * beat, so for up to one interval they may still redirect a client here; it gets a 503 or a
     * refused connection and retries.
     *
     * <p>Cancelling doesn't stop a beat that is already under way: it finishes before the removal,
     * or finds {@code left} set. Otherwise it could add this instance back.
     */
    @EventListener(ContextClosedEvent.class)
    @Order(0)
    synchronized void leave() {
        left = true;
        if (heartbeat != null) heartbeat.cancel(false);
        if (self != null) redis.opsForZSet().remove(KEY, self);
    }

    private synchronized void beat() {
        if (left) return;
        long now = System.currentTimeMillis();
        var zset = redis.opsForZSet();
        zset.add(KEY, self, now + settings.ttl().toMillis());
        zset.removeRangeByScore(KEY, 0, now);
        var live = zset.rangeByScore(KEY, now, Double.MAX_VALUE).stream().sorted().toList();
        if (!live.equals(members)) {
            members = live;
            onChange.forEach(Runnable::run);
        }
    }

    String self() {
        return self;
    }

    List<String> members() {
        return members;
    }

    void onChange(Runnable listener) {
        onChange.add(listener);
    }
}
