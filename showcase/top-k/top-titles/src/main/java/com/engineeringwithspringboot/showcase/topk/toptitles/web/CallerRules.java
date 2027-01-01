package com.engineeringwithspringboot.showcase.topk.toptitles.web;

import com.engineeringwithspringboot.showcase.topk.toptitles.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here (contracts/README.md, "Caller tokens"). A path without a rule is nobody's. */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            new Rule("/v1/board", "gateway"),
            new Rule("/v1/titles", "gateway"),
            new Rule("/v1/sheets", "gateway"),
            new Rule("/api/counting", "gateway"),
            new Rule("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
