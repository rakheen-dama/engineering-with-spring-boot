package com.engineeringwithspringboot.scalingreads.stampede;

import org.springframework.stereotype.Component;

/** The app's gate: never holds anyone. */
@Component
class OpenMissGate implements CacheMissGate {

    @Override
    public void afterMiss(String cacheKey) {
    }
}
