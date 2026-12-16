package com.engineeringwithspringboot.digitalwallet.wallet.account;

import com.engineeringwithspringboot.digitalwallet.wallet.replica.ReadAfter;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AccountsController {

    /** {@code hot} is optional (Jackson 3 refuses a missing field for a primitive). */
    record OpenAccount(String userId, Boolean hot) {
    }

    record Entry(long id, String transactionId, String accountId, String direction, long amount, String createdAt) {
    }

    private final Accounts accounts;
    private final Shards shards;
    private final ReadAfter reads;

    AccountsController(Accounts accounts, Shards shards, ReadAfter reads) {
        this.accounts = accounts;
        this.shards = shards;
        this.reads = reads;
    }

    /** Opens the user's wallet account; {@code hot} marks one that will take many concurrent credits (a merchant). */
    @PostMapping("/accounts")
    ResponseEntity<Accounts.Account> open(@RequestBody OpenAccount body) {
        if (body.userId() == null || body.userId().isBlank()) {
            throw ApiException.badRequest("userId is required");
        }
        var account = accounts.open(body.userId(), Boolean.TRUE.equals(body.hot()));
        return ResponseEntity.status(account.created() ? HttpStatus.CREATED : HttpStatus.OK).body(account);
    }

    @GetMapping("/accounts/{id}/balance")
    Accounts.Balance balance(@PathVariable String id,
                             @RequestHeader(value = ReadAfter.HEADER, required = false) String readAfter) {
        return reads.balance(id, readAfter);
    }

    /** The account's ledger, newest first (its sub-accounts' entries included). */
    @GetMapping("/accounts/{id}/entries")
    List<Entry> entries(@PathVariable String id) {
        return shards.ofAccount(id).db().sql("""
                SELECT e.id, e.transaction_id::text, e.account_id, e.direction, e.amount, e.created_at::text
                FROM ledger_entries e JOIN accounts a ON a.id = e.account_id
                WHERE a.id = :id OR a.parent_id = :id ORDER BY e.id DESC LIMIT 100""")
                .param("id", id).query(Entry.class).list();
    }

    /** Internal: an account that takes no more credits (episode 12's compensation). */
    @PostMapping("/internal/accounts/{id}/freeze")
    Map<String, Object> freeze(@PathVariable String id) {
        accounts.freeze(shards.ofAccount(id), id);
        return Map.of("id", id, "frozen", true);
    }
}
