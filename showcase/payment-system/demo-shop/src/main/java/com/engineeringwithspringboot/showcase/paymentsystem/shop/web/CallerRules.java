package com.engineeringwithspringboot.showcase.paymentsystem.shop.web;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/demo", "gateway"),
            Rule.only("/v3/api-docs", "gateway"),
            Rule.open("/"));

    private CallerRules() {
    }
}
