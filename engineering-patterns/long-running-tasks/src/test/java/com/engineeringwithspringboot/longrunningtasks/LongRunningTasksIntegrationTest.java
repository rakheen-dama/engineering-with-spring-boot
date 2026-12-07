package com.engineeringwithspringboot.longrunningtasks;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The whole app on a random port, against real containers. One context is shared by every
 * test class. Timings are scaled down so a lease, a sweep and a burst take seconds, not minutes.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "longtasks.render.page-millis=50",
        "longtasks.workers.per-queue=3",
        "longtasks.workers.poll-interval=20ms",
        "longtasks.lease=1s",
        "longtasks.heartbeat-interval=250ms",
        "longtasks.reaper-interval=200ms",
        "longtasks.sweeper.interval=200ms",
        "longtasks.sweeper.age=1s",
        "longtasks.bounded.max-pending=300",
        "longtasks.split.fast-workers=2",
        "longtasks.split.slow-workers=1",
        "longtasks.split.fast-max-run=300ms",
        "longtasks.buffered.window=100",
})
@Import(TestcontainersConfiguration.class)
public @interface LongRunningTasksIntegrationTest {
}
