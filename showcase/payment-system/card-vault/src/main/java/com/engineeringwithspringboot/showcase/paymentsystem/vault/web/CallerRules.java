package com.engineeringwithspringboot.showcase.paymentsystem.vault.web;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/v1/tokens", "gateway"),
            Rule.only("/v1/elements", "gateway"),
            Rule.only("/internal/authorizations", "payment-service"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
