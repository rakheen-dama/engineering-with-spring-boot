package com.engineeringwithspringboot.showcase.uber.location.web;

import com.engineeringwithspringboot.showcase.uber.location.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here (contracts/README.md, "Caller tokens"). A path without a rule is nobody's. */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            new Rule("/api", "gateway"),
            new Rule("/v3/api-docs", "gateway"),
            new Rule("/internal/drivers/nearby", "matching-service"),
            new Rule("/internal/drivers/{driverId}/position", "ride-service"));

    private CallerRules() {
    }
}
