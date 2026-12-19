package com.engineeringwithspringboot.showcase.youtube.video.support;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** What requests see of an outage: the first one refused says it, and the sweep, which always asks the database, when it is over. */
@Component
public class DatabaseLog {

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(DatabaseLog.class), "Postgres");

    public void failed(Throwable why) {
        log.failed(why);
    }

    public void answered() {
        log.answered();
    }
}
