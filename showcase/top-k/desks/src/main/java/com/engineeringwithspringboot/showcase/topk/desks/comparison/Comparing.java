package com.engineeringwithspringboot.showcase.topk.desks.comparison;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.Books.Span;
import com.engineeringwithspringboot.showcase.topk.desks.books.DatabaseErrors;
import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison.Reason;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Desks;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Dueslip;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Dueslip.Board;
import com.engineeringwithspringboot.showcase.topk.desks.lending.Lending;
import com.engineeringwithspringboot.showcase.topk.desks.lending.Titles;
import com.engineeringwithspringboot.showcase.topk.desks.support.Refused;
import com.engineeringwithspringboot.showcase.topk.desks.support.Refused.Code;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Compares the desks' books with the board (contracts/stand-in.md, "Comparing the books"). First the books have to stand still:
 * nobody lends, everything that can be handed in is, and every request that was ever sent has its 202, since one without may be
 * counted or not. Then the board has to have counted up to the last of them. Then it compares, once.
 */
@OnlyInTheDemo
@Component
public class Comparing {

    private static final Logger log = LoggerFactory.getLogger(Comparing.class);
    private static final List<String> WINDOWS = List.of("ever", "today", "this-month");

    private final Books books;
    private final Titles titles;
    private final Lending lending;
    private final Desks desks;
    private final Dueslip dueslip;
    private final InstantSource clock;
    private final DesksProperties properties;
    private final AtomicReference<Comparison> last = new AtomicReference<>();
    private volatile Thread working;

    Comparing(Books books, Titles titles, Lending lending, Desks desks, Dueslip dueslip, InstantSource clock, DesksProperties properties) {
        this.books = books;
        this.titles = titles;
        this.lending = lending;
        this.desks = desks;
        this.dueslip = dueslip;
        this.clock = clock;
        this.properties = properties;
    }

    /** Null before the first. */
    public Comparison last() {
        return last.get();
    }

    public void begin() {
        var begun = last.updateAndGet(before -> {
            if (before != null && before.running()) {
                throw new Refused(Code.COMPARISON_RUNNING);
            }
            return Comparison.begun(before == null ? 1 : before.id() + 1, clock.instant());
        });
        working = Thread.ofVirtual().name("comparison").start(() -> last.set(compare(begun)));
    }

    @PreDestroy
    void close() {
        var thread = working;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private Comparison compare(Comparison begun) {
        lending.pause();
        try {
            if (!settled()) {
                return begun.failed(Reason.UNSETTLED, clock.instant(), toHandIn());
            }
            var boards = counted(books(books::lastAcceptedAt).orElse(Instant.MIN));
            if (boards.isEmpty()) {
                return begun.failed(Reason.NOT_COUNTED_YET, clock.instant(), toHandIn());
            }
            return begun.done(clock.instant(), oldest(boards), toHandIn(), windows(boards));
        } catch (InterruptedException e) {
            return begun.failed(null, clock.instant(), 0);
        } catch (RuntimeException e) {
            log.warn("the books couldn't be compared", e);
            return begun.failed(null, clock.instant(), 0);
        } finally {
            desks.goOn();
            lending.resume();
        }
    }

    /**
     * Lets the desks hand in what they can, then has them stand still, and waits for the last 202. Three quarters of the time are
     * for the first, so that requests that are only many don't end as unsettled.
     */
    private boolean settled() throws InterruptedException {
        long most = properties.settleWithin().toNanos();
        long began = System.nanoTime();
        boolean still = false;
        while (true) {
            var reach = desks.reach();
            boolean noneUnderWay = desks.underWay() == 0;                // looked at first: what has ended since is in the books
            var open = books(() -> books.unsettled(reach));
            long passed = System.nanoTime() - began;
            if (still && open.sent() == 0) {
                return true;
            }
            if (passed > most || reach.lineCut() && noneUnderWay && open.behindLine() > 0) {
                return false;
            }
            if (!still && (!open.more() || passed > most * 3 / 4)) {
                desks.standStill();
                still = true;
                continue;
            }
            Thread.sleep(properties.lookEvery());
        }
    }

    /** The three boards, once all of them have counted what was accepted up to then; none if that takes too long. */
    private Map<String, Board> counted(Instant lastAccepted) throws InterruptedException {
        long until = System.nanoTime() + properties.countedWithin().toNanos();
        do {
            try {
                var boards = WINDOWS.stream().collect(Collectors.toMap(window -> window, dueslip::board));
                if (boards.values().stream().allMatch(board -> board.countedUpTo().isAfter(lastAccepted))) {
                    return boards;
                }
            } catch (RestClientException e) {
                log.debug("no board: {}", e.getMessage());
            }
            Thread.sleep(properties.lookEvery());
        } while (System.nanoTime() < until);
        return Map.of();
    }

    private List<Comparison.Window> windows(Map<String, Board> boards) throws InterruptedException {
        var spans = WINDOWS.stream().map(window -> new Span(boards.get(window).start(), boards.get(window).end())).toList();
        var handedIn = books(() -> books.handedIn(spans));
        var none = new LinkedHashMap<>(titles.opening());
        none.replaceAll((title, loans) -> 0L);
        var compared = new ArrayList<Comparison.Window>();
        for (int i = 0; i < WINDOWS.size(); i++) {
            var window = WINDOWS.get(i);
            compared.add(TitleByTitle.compare(window, window.equals("ever") ? titles.opening() : none, handedIn.get(i), boards.get(window)));
        }
        return compared;
    }

    private static Instant oldest(Map<String, Board> boards) {
        return boards.values().stream().map(Board::countedUpTo).min(Instant::compareTo).orElseThrow();
    }

    private long toHandIn() throws InterruptedException {
        return books(books::figures).toHandIn();
    }

    /** Asks the books, again if they are away for a moment. */
    private <T> T books(Supplier<T> question) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            try {
                return question.get();
            } catch (RuntimeException e) {
                if (!DatabaseErrors.away(e) || System.nanoTime() > until) {
                    throw e;
                }
                Thread.sleep(properties.lookEvery());
            }
        }
    }
}
