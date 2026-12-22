package com.engineeringwithspringboot.showcase.strava.activity.web;

import com.engineeringwithspringboot.showcase.strava.activity.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here; a path without a rule is nobody's (contracts/README.md, "Caller tokens"). */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            Rule.only("/api", "gateway"),
            Rule.only("/v3/api-docs", "gateway"));

    private CallerRules() {
    }
}
