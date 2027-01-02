package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.springframework.core.NestedExceptionUtils;

/**
 * Something this service needs: one line in the log when it goes, one when it is back, however many notice. It is back at the first answer
 * after 10 s without a failure: one that is only slow fails and answers in turns, and would fill the log.
 */
public final class OutageLog {

    private static final long QUIET = Duration.ofSeconds(10).toNanos();

    private final Logger log;
    private final String what;
    private final LongSupplier nanos;
    private final AtomicBoolean away = new AtomicBoolean();
    private volatile long lastFailure;

    public OutageLog(Logger log, String what) {
        this(log, what, System::nanoTime);
    }

    OutageLog(Logger log, String what, LongSupplier nanos) {
        this.log = log;
        this.what = what;
        this.nanos = nanos;
    }

    public void failed(Throwable why) {
        lastFailure = nanos.getAsLong();
        if (!away.get() && away.compareAndSet(false, true)) {
            var cause = NestedExceptionUtils.getMostSpecificCause(why);
            log.warn("{} isn't answering; trying on quietly ({}: {})", what, cause.getClass().getSimpleName(), cause.getMessage());
        }
    }

    public void answered() {
        if (away.get() && nanos.getAsLong() - lastFailure >= QUIET && away.compareAndSet(true, false)) {
            log.info("{} is back", what);
        }
    }
}
