package com.engineeringwithspringboot.showcase.youtube.video.support;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

/** Something this service needs: one line in the log when it goes, one when it is back, however many requests see it. */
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
            log.warn("{} isn't answering ({}: {})", what, why.getClass().getSimpleName(), why.getMessage());
        }
    }

    public void answered() {
        if (away.get() && away.compareAndSet(true, false)) {
            log.info("{} is back", what);
        }
    }
}
