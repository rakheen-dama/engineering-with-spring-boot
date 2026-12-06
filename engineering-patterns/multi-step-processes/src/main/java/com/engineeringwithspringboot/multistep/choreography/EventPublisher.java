package com.engineeringwithspringboot.multistep.choreography;

import com.engineeringwithspringboot.multistep.support.Action;
import org.jspecify.annotations.Nullable;

/** How a worker records "I handled this event" and announces what happened next. Two ways: episode 6's two strategies. */
public interface EventPublisher {

    void handled(String worker, OrderEvent event, @Nullable Action action, OrderEvent.@Nullable Type next);
}
