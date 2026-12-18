package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/v1", "gateway"),
            Rule.only("/dashboard", "gateway"),
            Rule.only("/operator", "gateway"),
            Rule.only("/internal/signing-keys", "gateway"),
            Rule.only("/internal/transactions", "reconciliation-service"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
