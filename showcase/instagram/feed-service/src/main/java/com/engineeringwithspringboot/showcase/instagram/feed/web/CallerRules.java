package com.engineeringwithspringboot.showcase.instagram.feed.web;

import com.engineeringwithspringboot.showcase.instagram.feed.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here (contracts/README.md). A path without a rule is nobody's. */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            new Rule("/api", "gateway"),
            new Rule("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
