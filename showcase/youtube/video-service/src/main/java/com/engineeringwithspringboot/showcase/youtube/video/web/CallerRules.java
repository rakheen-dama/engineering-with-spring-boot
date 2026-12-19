package com.engineeringwithspringboot.showcase.youtube.video.web;

import com.engineeringwithspringboot.showcase.youtube.video.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; the first rule that covers a path decides (contracts/README.md). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/api", "gateway"),
            Rule.only("/internal", "processing-service"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
