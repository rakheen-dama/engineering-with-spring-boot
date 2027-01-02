package com.engineeringwithspringboot.showcase.instagram.gateway.web;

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

    /** @param seen what the first request that saw it was told, and why */
    void failed(String service, String seen) {
        if (away.add(service)) {
            log.warn("{} isn't answering: {}", service, seen);
        }
    }

    public void answered(String service) {
        if (away.remove(service)) {
            log.info("{} is back", service);
        }
    }
}
