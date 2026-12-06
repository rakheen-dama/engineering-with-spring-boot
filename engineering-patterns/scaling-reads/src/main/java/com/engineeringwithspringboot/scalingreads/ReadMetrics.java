package com.engineeringwithspringboot.scalingreads;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Component
public class ReadMetrics {

    private final AtomicInteger dbReads = new AtomicInteger(0);
    private final ConcurrentHashMap<String, AtomicInteger> keyAccesses = new ConcurrentHashMap<>();

    public void recordDbRead() {
        dbReads.incrementAndGet();
    }

    public void recordKeyAccess(String cacheKey) {
        keyAccesses.computeIfAbsent(cacheKey, k -> new AtomicInteger()).incrementAndGet();
    }

    public int dbReadCount() {
        return dbReads.get();
    }

    public Map<String, Integer> keyAccessCounts() {
        return keyAccesses.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().get()));
    }

    public void reset() {
        dbReads.set(0);
        keyAccesses.clear();
    }
}
