package com.engineeringwithspringboot.showcase.youtube.processing.web;

import com.engineeringwithspringboot.showcase.youtube.processing.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/api", "gateway"),
            Rule.only("/storage-events", "storage"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
