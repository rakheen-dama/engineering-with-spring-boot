package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.follow.web.UserId;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The graph, for feed-service (contracts/openapi/internal-api.yaml). */
@RestController
@RequestMapping("/internal/people/{personId}")
class GraphController {

    private static final String LIMITS = "must be from 1 to 1000";

    record AccountNow(String personId, long followers, boolean popular) {
    }

    record PersonIds(List<String> personIds) {
    }

    record Standing(boolean follows, boolean popular) {
    }

    private final Accounts accounts;
    private final Follows follows;
    private final PopularAccounts popular;

    GraphController(Accounts accounts, Follows follows, PopularAccounts popular) {
        this.accounts = accounts;
        this.follows = follows;
        this.popular = popular;
    }

    @GetMapping
    AccountNow account(@PathVariable @UserId String personId) {
        return accounts.find(personId).map(a -> new AccountNow(a.id(), a.followers(), a.popular()))
                .orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }

    @GetMapping("/followers")
    Follows.Page followers(@PathVariable @UserId String personId, @RequestParam(required = false) @UserId String after,
                           @RequestParam @Min(value = 1, message = LIMITS) @Max(value = 1_000, message = LIMITS) int limit) {
        return follows.followers(personId, after, limit);
    }

    @GetMapping("/following")
    Follows.Page following(@PathVariable @UserId String personId, @RequestParam(required = false) @UserId String after,
                           @RequestParam @Min(value = 1, message = LIMITS) @Max(value = 1_000, message = LIMITS) int limit) {
        return follows.following(personId, after, limit);
    }

    @GetMapping("/popular-following")
    PersonIds popularFollowing(@PathVariable @UserId String personId) {
        return new PersonIds(popular.followedBy(personId));
    }

    /** Both are read consistently: a worker decides by this what to do to a feed. */
    @GetMapping("/following/{authorId}")
    Standing standing(@PathVariable @UserId String personId, @PathVariable @UserId String authorId) {
        return new Standing(follows.follows(personId, authorId), accounts.find(authorId).map(Account::popular).orElse(false));
    }
}
