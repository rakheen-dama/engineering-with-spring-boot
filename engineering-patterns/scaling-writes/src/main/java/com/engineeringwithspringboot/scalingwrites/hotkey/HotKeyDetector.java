package com.engineeringwithspringboot.scalingwrites.hotkey;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Episode 8: local statistics, no coordination. Each instance counts the likes it sees per post
 * in one-second windows; a post that got more than the threshold in this window or the last is
 * hot. Instances may disagree for a moment, which is fine: readers add up every slot anyway.
 */
@Component
public class HotKeyDetector {

    private final long threshold;
    private volatile Map<Long, AtomicLong> current = new ConcurrentHashMap<>();
    private volatile Map<Long, AtomicLong> previous = new ConcurrentHashMap<>();

    public HotKeyDetector(ScalingWritesProperties props) {
        this.threshold = props.hotKey().thresholdPerSecond();
    }

    /** Counts one like and says whether the post is hot. */
    public boolean recordAndCheck(long postId) {
        long now = current.computeIfAbsent(postId, _ -> new AtomicLong()).incrementAndGet();
        var before = previous.get(postId);
        return now > threshold || (before != null && before.get() > threshold);
    }

    @Scheduled(fixedRate = 1_000)
    void nextWindow() {
        previous = current;
        current = new ConcurrentHashMap<>();
    }
}
