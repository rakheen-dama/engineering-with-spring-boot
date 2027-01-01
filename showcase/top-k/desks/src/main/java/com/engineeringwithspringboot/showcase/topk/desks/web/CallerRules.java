package com.engineeringwithspringboot.showcase.topk.desks.web;

import com.engineeringwithspringboot.showcase.topk.desks.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here (contracts/README.md, "Caller tokens"). A path without a rule is nobody's. */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            new Rule("/api/demo", "gateway"),
            new Rule("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
