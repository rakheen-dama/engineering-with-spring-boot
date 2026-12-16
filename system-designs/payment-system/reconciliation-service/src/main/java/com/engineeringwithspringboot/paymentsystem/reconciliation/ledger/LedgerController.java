package com.engineeringwithspringboot.paymentsystem.reconciliation.ledger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The merchant's balance (through the gateway, as Stripe's {@code GET /v1/balance}), and the ledger's own checks. */
@RestController
class LedgerController {

    private final Ledger ledger;
    private final JdbcClient jdbc;

    LedgerController(Ledger ledger, JdbcClient jdbc) {
        this.ledger = ledger;
        this.jdbc = jdbc;
    }

    record BalanceView(String object, List<Ledger.Balance> available) {
    }

    @GetMapping("/v1/balance")
    BalanceView balance(@RequestHeader("X-Merchant-Id") String merchantId) {
        return new BalanceView("balance", ledger.balance(merchantId));
    }

    /** Transactions whose clearing account doesn't net to zero. */
    @GetMapping("/internal/ledger/clearing")
    List<Ledger.OpenItem> clearing() {
        return ledger.clearing();
    }

    /** Every account's sum, and the total over all entries, which double-entry keeps at zero. */
    @GetMapping("/internal/ledger/trial-balance")
    Map<String, Object> trialBalance() {
        record Row(String account, long amount) {
        }
        var accounts = new LinkedHashMap<String, Long>();
        jdbc.sql("SELECT account, sum(amount) AS amount FROM entries GROUP BY account ORDER BY account")
                .query(Row.class).list().forEach(r -> accounts.put(r.account(), r.amount()));
        return Map.of("accounts", accounts, "total", accounts.values().stream().mapToLong(Long::longValue).sum());
    }
}
