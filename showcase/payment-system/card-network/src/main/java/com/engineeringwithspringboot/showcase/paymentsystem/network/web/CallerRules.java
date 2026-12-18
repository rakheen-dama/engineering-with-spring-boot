package com.engineeringwithspringboot.showcase.paymentsystem.network.web;

import com.engineeringwithspringboot.showcase.paymentsystem.network.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/authorizations", "card-vault"),
            Rule.only("/inquiries", "reconciliation-service"),
            Rule.only("/reversals", "reconciliation-service"),
            Rule.only("/settlement-files", "reconciliation-service"),
            Rule.only("/demo", "gateway"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
