package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Wallets;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.Activity;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.MovementView;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity.Page;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox.Outbox;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Fact;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.transfers.Transfers;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What a person does with their wallet. Whose it is comes from the gateway, never from the request itself. */
@RestController
@RequestMapping("/api")
class WalletController {

    record Wallet(String handle, String name, String kind, long balance, long onHold) {
    }

    record NewTransfer(
            @NotNull(message = "is required")
            @Pattern(regexp = PeopleController.HANDLE, message = PeopleController.HANDLE_MESSAGE) String to,
            @NotNull(message = "is required") @Min(value = 1, message = "must be at least 1 cent")
            @Max(value = 1_000_000, message = "must be at most 1000000 cents") Long amount,
            @CodePointLength(max = 80, message = "must be at most 80 characters") String note) {

        String noteOrNull() {
            return note == null || note.isBlank() ? null : note;
        }
    }

    record Waiting(long waiting, Instant oldestAt, List<Fact> facts) {
    }

    private final Callers callers;
    private final Wallets wallets;
    private final Transfers transfers;
    private final Activity activity;
    private final Outbox outbox;

    WalletController(Callers callers, Wallets wallets, Transfers transfers, Activity activity, Outbox outbox) {
        this.callers = callers;
        this.wallets = wallets;
        this.transfers = transfers;
        this.activity = activity;
        this.outbox = outbox;
    }

    @Operation(summary = "The caller, what they have, and what is on hold for their cash-outs")
    @GetMapping("/wallet")
    Wallet wallet(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId) {
        var me = callers.person(userId);
        var holding = wallets.of(me);
        var person = Person.of(me);
        return new Wallet(person.handle(), person.name(), person.kind(), holding.balance(), holding.onHold());
    }

    @Operation(summary = "Pay somebody", description = "Final when it answers. 201 the first time; 200 with replayed: true "
            + "and the same movement for the same request under the same key. After a 422 nothing is recorded and the key is "
            + "free. 503, or no answer: send it again with its key.")
    @PostMapping("/transfers")
    ResponseEntity<Transfers.Answer> transfer(
            @Parameter(hidden = true) @RequestHeader(Callers.USER) String userId,
            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[\\x21-\\x7e]{1,255}", message = "must be 1 to 255 printable characters without blanks") String key,
            @Valid @RequestBody NewTransfer request) {
        var answer = transfers.pay(callers.person(userId), request.to(), request.amount(), request.noteOrNull(), key);
        return ResponseEntity.status(answer.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(answer);
    }

    @Operation(summary = "The caller's activity, newest first")
    @GetMapping("/movements")
    Page<MovementView> movements(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId,
                                 @RequestParam(defaultValue = "25") @Min(value = 1, message = "must be from 1 to 100")
                                 @Max(value = 100, message = "must be from 1 to 100") int limit,
                                 @RequestParam(required = false) String cursor) {
        return activity.page(callers.person(userId), cursor, limit);
    }

    @Operation(summary = "One movement with its entries, and the others of the same top-up or cash-out")
    @GetMapping("/movements/{id}")
    Activity.Story movement(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId, @PathVariable String id) {
        var me = callers.person(userId);
        if (!id.matches("mv_[0-9A-Za-z]{24}")) {
            throw new NotFound("no such movement");
        }
        return activity.story(me, id);
    }

    @Operation(summary = "How far behind the notifications are")
    @GetMapping("/outbox")
    Waiting outbox(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId) {
        callers.person(userId);
        var backlog = outbox.backlog();
        return new Waiting(backlog.waiting(), backlog.oldestAt(), List.of(new Fact("outbox", backlog.waiting() == 0
                ? "notifications are up to date"
                : "notifications behind: " + backlog.waiting() + " waiting in the outbox")));
    }
}
