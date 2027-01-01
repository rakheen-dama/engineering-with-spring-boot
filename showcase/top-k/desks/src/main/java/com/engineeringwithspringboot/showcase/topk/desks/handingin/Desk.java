package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.DatabaseErrors;
import com.engineeringwithspringboot.showcase.topk.desks.books.Sealed;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One desk: hands in its requests one at a time, the oldest first, each until it is settled (contracts/stand-in.md, "Lending"). */
class Desk implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(Desk.class);
    private static final Duration BOOKS_AWAY = Duration.ofSeconds(1);

    private final String id;
    private final Desks desks;
    private final Switches switches;
    private final Books books;
    private final Semaphore told = new Semaphore(0);

    Desk(String id, Desks desks, Switches switches, Books books) {
        this.id = id;
        this.desks = desks;
        this.switches = switches;
        this.books = books;
    }

    /** There is something to hand in, perhaps. */
    void tell() {
        told.release();
    }

    @Override
    public void run() {
        try {
            while (!switches.closed()) {
                told.acquire();
                told.drainPermits();
                handInAll();
            }
        } catch (InterruptedException e) {
            // the end
        }
    }

    private void handInAll() throws InterruptedException {
        while (!switches.closed()) {
            try {
                var request = desks.next(id);
                if (request.isEmpty()) {
                    return;
                }
                handIn(request.get());
            } catch (RuntimeException e) {
                notWritten(e);
                switches.pause(id, BOOKS_AWAY);
            }
        }
    }

    /** The same request, until Dueslip has it or will never take it. */
    private void handIn(Sealed request) throws InterruptedException {
        var pause = desks.retryFirst;
        for (int tries = 1; ; tries++) {
            if (!request.first()) {
                switches.awaitReach(id);
            }
            if (switches.closed()) {
                return;
            }
            desks.begun(tries);
            try {
                if (settled(request, desks.dueslip.handIn(request))) {
                    return;
                }
            } finally {
                desks.ended();
            }
            switches.pause(id, pause);
            pause = pause.multipliedBy(2).compareTo(desks.retryMost) < 0 ? pause.multipliedBy(2) : desks.retryMost;
        }
    }

    private boolean settled(Sealed request, Answer answer) {
        try {
            return switch (answer) {
                case Answer.Accepted accepted -> {
                    desks.dueslipLog.answered();
                    if (switches.losesThisOne()) {
                        yield false;                                     // as if the line had broken: the desk knows nothing
                    }
                    books.settle(request, accepted.at());
                    yield true;
                }
                case Answer.Refused refused -> {
                    books.refuse(request);
                    log.warn("{}: a request of {} loans was refused, {}. It is the office's now", id, request.loans().size(), refused.why());
                    yield true;
                }
                case Answer.Unknown unknown -> {
                    desks.dueslipLog.failed(new IllegalStateException(unknown.why()));
                    yield false;
                }
            };
        } catch (RuntimeException e) {
            notWritten(e);                                              // so the desk doesn't know that it was taken, and asks again
            return false;
        }
    }

    private void notWritten(RuntimeException e) {
        if (DatabaseErrors.away(e)) {
            desks.booksLog.failed(e);
        } else {
            log.error("{} can't go on; it tries again", id, e);
        }
    }
}
