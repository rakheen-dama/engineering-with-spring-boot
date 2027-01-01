package com.engineeringwithspringboot.showcase.topk.desks.web;

import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparing;
import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Desks;
import com.engineeringwithspringboot.showcase.topk.desks.lending.Lending;
import com.engineeringwithspringboot.showcase.topk.desks.support.Refused.Code;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.InstantSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The buttons (contracts/openapi/stand-in.yaml). Each answers how things stand. The books are read first: if they aren't
 * answering, nothing has been switched.
 */
@OnlyInTheDemo
@RestController
@RequestMapping("/api/demo")
class DemoController {

    record Lent(@NotNull(message = "is missing") @Min(value = 0, message = "must be from 0 to 2,000")
                @Max(value = 2_000, message = "must be from 0 to 2,000") Integer loansPerSecond) {
    }

    record Van(@NotNull(message = "is missing") Boolean outOfReach) {
    }

    record Line(@NotNull(message = "is missing") Boolean cut) {
    }

    record LostAnswers(@NotNull(message = "is missing") @Min(value = 1, message = "must be from 1 to 100")
                       @Max(value = 100, message = "must be from 1 to 100") Integer count) {
    }

    record Standing(boolean ready, Pace lending, Loans loans, Requests requests, VanStanding van, LineStanding line, int answersToLose,
                    Comparison comparison, Instant serverTime) {
    }

    record Pace(int loansPerSecond) {
    }

    record Loans(long lent, long handedIn, long toHandIn) {
    }

    record Requests(int waiting, int repeated) {
    }

    record VanStanding(boolean outOfReach, long loansOnBoard) {
    }

    record LineStanding(boolean cut) {
    }

    private final Books books;
    private final Lending lending;
    private final Desks desks;
    private final Comparing comparing;
    private final InstantSource clock;

    DemoController(Books books, Lending lending, Desks desks, Comparing comparing, InstantSource clock) {
        this.books = books;
        this.lending = lending;
        this.desks = desks;
        this.comparing = comparing;
        this.clock = clock;
    }

    @Operation(summary = "How things stand")
    @MayAnswer({Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @GetMapping("/desks")
    Standing desks() {
        return after(() -> { });
    }

    @Operation(summary = "Lend this many books a second from now on; 0 stops new lending, and what is waiting is still handed in")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @PutMapping("/lending")
    Standing lend(@Valid @RequestBody Lent lent) {
        return after(() -> lending.lend(lent.loansPerSecond()));
    }

    @Operation(summary = "Take the van out of reach, or bring it back")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @PutMapping("/van")
    Standing van(@Valid @RequestBody Van van) {
        return after(() -> desks.van(van.outOfReach()));
    }

    @Operation(summary = "Cut the line for everyone, or reconnect")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @PutMapping("/line")
    Standing line(@Valid @RequestBody Line line) {
        return after(() -> desks.line(line.cut()));
    }

    @Operation(summary = "Lose the next answers (added to those still to be lost, 100 at most)")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @PostMapping("/lost-answers")
    Standing loseAnswers(@Valid @RequestBody LostAnswers lost) {
        return after(() -> desks.loseAnswers(lost.count()));
    }

    @Operation(summary = "Compare the books with the board. The result is in comparison, by its id")
    @MayAnswer({Code.COMPARISON_RUNNING, Code.BUSY, Code.BOOKS_UNAVAILABLE})
    @PostMapping("/comparison")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Standing compare() {
        return after(comparing::begin);
    }

    private Standing after(Runnable change) {
        var figures = books.figures();
        change.run();
        var state = desks.state();
        return new Standing(figures.ready(), new Pace(lending.loansPerSecond()),
                new Loans(figures.lent(), figures.handedIn(), figures.toHandIn()), new Requests(figures.waiting(), desks.repeated()),
                new VanStanding(state.reach().vanAway(), figures.onBoard()), new LineStanding(state.reach().lineCut()), state.answersToLose(),
                comparing.last(), clock.instant());
    }
}
