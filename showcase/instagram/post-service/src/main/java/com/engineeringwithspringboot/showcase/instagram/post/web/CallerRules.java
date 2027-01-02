package com.engineeringwithspringboot.showcase.instagram.post.web;

import com.engineeringwithspringboot.showcase.instagram.post.web.CallerTokens.Rule;
import java.util.List;

/** Which caller may use which paths here (contracts/README.md). A path without a rule is nobody's. */
final class CallerRules {

    static final List<Rule> RULES = List.of(
            new Rule("/api", "gateway"),
            new Rule("/v3/api-docs", "gateway"),
            new Rule("/internal/posts", "feed-service"),
            new Rule("/internal/authors", "feed-service"),
            new Rule("/internal/drafts", "processing-service"));

    private CallerRules() {
    }
}
