package com.engineeringwithspringboot.showcase.topk.desks.books;

import com.engineeringwithspringboot.showcase.topk.desks.support.OutageLog;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Says once that the books' database is away, and once that it is back. */
@Component
public class BooksLog {

    private final OutageLog outages = new OutageLog(LoggerFactory.getLogger(BooksLog.class), "The books' database");

    public void failed(Throwable why) {
        if (DatabaseErrors.withoutTables(why)) {
            return;                                  // it is there and new: the next round makes them
        }
        outages.failed(why);
    }

    public void answered() {
        outages.answered();
    }
}
