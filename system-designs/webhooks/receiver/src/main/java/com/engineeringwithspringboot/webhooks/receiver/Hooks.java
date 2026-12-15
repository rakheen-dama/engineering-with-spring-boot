package com.engineeringwithspringboot.webhooks.receiver;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** The customer's hooks by name. A hook nobody configured exists with no secrets: it rejects every webhook. */
@Component
public class Hooks {

    private final Map<String, Hook> hooks = new ConcurrentHashMap<>();

    public Hook get(String name) {
        return hooks.computeIfAbsent(name, n -> new Hook(Hook.Settings.DEFAULT));
    }

    /** Replaces a hook's settings; its log starts again, and anything it held is let go. */
    public void configure(String name, Hook.Settings settings) {
        var previous = hooks.put(name, new Hook(settings));
        if (previous != null) {
            previous.release();
        }
    }

    public void releaseAll() {
        hooks.values().forEach(Hook::release);
    }
}
