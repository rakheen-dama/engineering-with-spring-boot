package com.engineeringwithspringboot.showcase.youtube.processing.support;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One log line when something this service needs goes, and one when it is back: not one for each call in between. */
public final class Link {

    private static final Logger log = LoggerFactory.getLogger(Link.class);

    private final String what;
    private final AtomicBoolean away = new AtomicBoolean();

    public Link(String what) {
        this.what = what;
    }

    public void answered() {
        if (away.get() && away.compareAndSet(true, false)) {
            log.info("{} is answering again", what);
        }
    }

    /** @param why for the log: never an address with a signature, or a secret */
    public void failed(String why) {
        if (away.compareAndSet(false, true)) {
            log.warn("{} isn't answering: {}", what, why);
        }
    }
}
