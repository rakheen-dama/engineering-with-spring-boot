package com.engineeringwithspringboot.showcase.topk.desks.lending;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.BooksLog;
import com.engineeringwithspringboot.showcase.topk.desks.books.DatabaseErrors;
import com.engineeringwithspringboot.showcase.topk.desks.books.Loan;
import com.engineeringwithspringboot.showcase.topk.desks.books.Tables;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Desks;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once a second: writes down what was lent since the last time, seals it, and tells the desks that have something to hand in.
 * While the books can't be written nobody lends anything, since a loan that isn't in them would be lost.
 */
@OnlyInTheDemo
@Component
public class Lending {

    private static final Logger log = LoggerFactory.getLogger(Lending.class);

    /** The most that is made up for after a round that took long. */
    private static final Duration MOST = Duration.ofSeconds(5);
    private static final Duration FIRST_FROM = Duration.ofDays(6);
    private static final Duration FIRST_TO = Duration.ofHours(2);

    /** @param since nobody lent at this pace before */
    private record Pace(int perSecond, Instant since) {
    }

    private final Draw draw;
    private final Books books;
    private final Tables tables;
    private final Desks desks;
    private final BooksLog booksLog;
    private final InstantSource clock;
    private final int firstLoans;

    private volatile Pace pace;
    private Instant last;
    private double owed;                 // the part of a loan that the last round left over
    private boolean paused;

    Lending(Draw draw, Books books, Tables tables, Desks desks, BooksLog booksLog, InstantSource clock, DesksProperties properties) {
        this.draw = draw;
        this.books = books;
        this.tables = tables;
        this.desks = desks;
        this.booksLog = booksLog;
        this.clock = clock;
        this.firstLoans = properties.firstLoans();
        this.last = clock.instant();
        this.pace = new Pace(0, last);
    }

    public int loansPerSecond() {
        return pace.perSecond();
    }

    public void lend(int loansPerSecond) {
        pace = new Pace(loansPerSecond, clock.instant());
    }

    /** Once this returns nothing new is lent. What is lent already is still sealed and handed in. */
    public synchronized void pause() {
        paused = true;
    }

    public synchronized void resume() {
        paused = false;
        last = clock.instant();
    }

    @Scheduled(fixedDelayString = "${desks.seal-every}")
    synchronized void round() {
        var now = clock.instant();
        try {
            tables.ready();
            books.lendFirst(() -> draw.loans(firstLoans, now.minus(FIRST_FROM), now.minus(FIRST_TO)));
            books.lend(since(now));
            desks.tell(books.waiting(desks.reach()));
            booksLog.answered();
        } catch (RuntimeException e) {
            if (DatabaseErrors.away(e)) {
                booksLog.failed(e);
            } else {
                log.error("nothing could be lent", e);
            }
        } finally {
            last = now;
        }
    }

    private Map<String, List<Loan>> since(Instant now) {
        var current = pace;
        if (paused || current.perSecond() == 0) {
            owed = 0;
            return Map.of();
        }
        var from = current.since().isAfter(last) ? current.since() : last;
        if (from.isBefore(now.minus(MOST))) {
            from = now.minus(MOST);
        }
        owed += current.perSecond() * Math.max(0, Duration.between(from, now).toMillis()) / 1000.0;
        int count = (int) owed;
        owed -= count;
        return draw.loans(count, from, now);
    }
}
