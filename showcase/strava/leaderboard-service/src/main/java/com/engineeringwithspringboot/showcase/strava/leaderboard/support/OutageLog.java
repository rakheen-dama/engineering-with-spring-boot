package com.engineeringwithspringboot.showcase.strava.leaderboard.support;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.springframework.core.NestedExceptionUtils;

/** Something this service needs: one line in the log when it goes, one when it is back, however many notice. */
public final class OutageLog {

    private final Logger log;
    private final String what;
    private final AtomicBoolean away = new AtomicBoolean();

    public OutageLog(Logger log, String what) {
        this.log = log;
        this.what = what;
    }

    public void failed(Throwable why) {
        if (!away.get() && away.compareAndSet(false, true)) {
            var cause = NestedExceptionUtils.getMostSpecificCause(why);
            log.warn("{} isn't answering; trying on quietly ({}: {})", what, cause.getClass().getSimpleName(), cause.getMessage());
        }
    }

    public void answered() {
        if (away.get() && away.compareAndSet(true, false)) {
            log.info("{} is back", what);
        }
    }
}
