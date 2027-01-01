package com.engineeringwithspringboot.showcase.topk.gateway.web;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Services that don't answer: one line in the log when one goes, one when it is back, however many requests see it. */
@Component
public class Outages {

    private static final Logger log = LoggerFactory.getLogger(Outages.class);

    private final Set<String> away = ConcurrentHashMap.newKeySet();
    /** When the newest request that was answered had gone out, as System.nanoTime(). */
    private final Map<String, Long> newestAnswered = new ConcurrentHashMap<>();

    /**
     * @param asked when the request went out. One that the service left hanging while it was away ends after it is back: if a newer
     *              one has been answered, that isn't another outage
     * @param seen what the first request that saw it was told, and why
     */
    void failed(String service, long asked, String seen) {
        var newest = newestAnswered.get(service);
        if ((newest == null || newest - asked <= 0) && away.add(service)) {
            log.warn("{} isn't answering: {}", service, seen);
        }
    }

    public void answered(String service, long asked) {
        newestAnswered.merge(service, asked, (one, other) -> one - other > 0 ? one : other);
        if (away.remove(service)) {
            log.info("{} is back", service);
        }
    }
}
