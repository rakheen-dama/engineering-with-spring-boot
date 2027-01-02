package com.engineeringwithspringboot.showcase.instagram.follow.people;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Few accounts are popular, so the list of them is kept for 5 s, and those a reader follows are picked out of their follows. */
@Component
class PopularAccounts {

    private static final Duration KEPT = Duration.ofSeconds(5);

    private record Known(Set<String> ids, Instant since) {
    }

    private final Accounts accounts;
    private final Follows follows;
    private final InstantSource clock;
    private volatile Known known = new Known(Set.of(), Instant.EPOCH);

    PopularAccounts(Accounts accounts, Follows follows, InstantSource clock) {
        this.accounts = accounts;
        this.follows = follows;
        this.clock = clock;
    }

    List<String> followedBy(String person) {
        var popular = now();
        return popular.isEmpty() ? List.of() : follows.followedBy(person).stream().filter(popular::contains).sorted().toList();
    }

    /** Whoever finds the list too old asks anew, also several at once: nobody waits for somebody else's question. */
    private Set<String> now() {
        var now = clock.instant();
        if (Duration.between(known.since(), now).compareTo(KEPT) >= 0) {
            known = new Known(accounts.popular(), now);
        }
        return known.ids();
    }
}
