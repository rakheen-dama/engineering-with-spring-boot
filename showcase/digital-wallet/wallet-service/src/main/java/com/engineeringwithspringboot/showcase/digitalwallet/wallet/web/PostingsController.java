package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Wallets;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.IdempotencyKey;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Ledger;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posting;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Fact;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.transfers.PostingFacts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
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

/** What funding-service asks for, and nobody else: how money from and to the outside world is posted. */
@RestController
@RequestMapping("/internal")
class PostingsController {

    record AccountOfUser(String accountId) {
    }

    record NewPosting(
            @NotNull(message = "is required")
            @Pattern(regexp = "top_up|cash_out_(hold|paid|given_back|returned)", message = "is not a step of a top-up or cash-out")
            String kind,
            @NotNull(message = "is required") String accountId,
            @NotNull(message = "is required") @Min(value = 1, message = "must be at least 1 cent")
            @Max(value = 1_000_000, message = "must be at most 1000000 cents") Long amount,
            @NotNull(message = "is required")
            @Pattern(regexp = "(tu|co)_[0-9A-Za-z]{24}", message = "must name a top-up or cash-out") String reference) {
    }

    record PostingAnswer(String movementId, Instant occurredAt, boolean replayed, List<Fact> facts) {
    }

    record RecordedStep(String kind, String accountId, long amount, String movementId, Instant occurredAt) {
    }

    record Recorded(List<RecordedStep> items) {
    }

    private final Accounts accounts;
    private final Wallets wallets;
    private final Ledger ledger;

    PostingsController(Accounts accounts, Wallets wallets, Ledger ledger) {
        this.accounts = accounts;
        this.wallets = wallets;
        this.ledger = ledger;
    }

    @GetMapping("/accounts/{userId}")
    AccountOfUser account(@PathVariable String userId) {
        if (!userId.matches("usr_[0-9A-Za-z]{24}")) {
            throw new NotFound("no such person");
        }
        return accounts.ofUser(userId).map(account -> new AccountOfUser(account.id()))
                .orElseThrow(() -> new NotFound("no such person"));
    }

    @PostMapping("/postings")
    ResponseEntity<PostingAnswer> post(
            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[\\x21-\\x7e]{1,255}", message = "must be 1 to 255 printable characters without blanks") String key,
            @Valid @RequestBody NewPosting request) {
        var account = accounts.withId(request.accountId()).filter(found -> !found.walletsOwn())
                .orElseThrow(() -> new NotFound("no such account"));
        var posted = ledger.post(Posting.outside(Kind.of(request.kind()), account, request.amount(), request.reference(),
                new IdempotencyKey(IdempotencyKey.FUNDING, key)));
        return ResponseEntity.status(posted.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new PostingAnswer(posted.movement().id(), posted.movement().createdAt(), posted.replayed(),
                        posted.replayed() ? List.of(PostingFacts.replayed(posted, Instant.now())) : List.of()));
    }

    /** What was posted for one top-up or cash-out, for a caller that heard {@code movement-recorded}. */
    @GetMapping("/postings")
    Recorded recorded(@RequestParam
            @Pattern(regexp = "(tu|co)_[0-9A-Za-z]{24}", message = "must name a top-up or cash-out") String reference) {
        return new Recorded(ledger.recorded(reference).stream().map(movement -> new RecordedStep(movement.kind().key(),
                movement.ownerAccount(), movement.amount(), movement.id(), movement.createdAt())).toList());
    }

    @GetMapping("/totals")
    Wallets.Totals totals() {
        return wallets.totals();
    }
}
