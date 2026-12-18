package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import com.engineeringwithspringboot.showcase.scalingreads.app.changes.Changes;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Fact;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Says in words what the backend did for a request: the "Behind the scenes" panel shows it. */
final class Facts {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC);

    private Facts() {
    }

    static List<Fact> of(Reading reading) {
        var facts = new ArrayList<Fact>();
        var page = reading.page();
        if (reading.found() == Reading.Found.REDIS_AWAY) {
            facts.add(new Fact("redis-away", "Redis is away: straight from Postgres"));
        }
        switch (reading.from()) {
            case CACHE -> facts.add(new Fact("cache", "From the cache: copy %d of %d, version %d. Built by %s at %s UTC. 1 Redis command, 0 queries"
                    .formatted(reading.copy(), Copies.COUNT, page.version(), page.builtBy(), TIME.format(page.builtAt()))));
            case WAITED -> facts.add(new Fact("waited", "Waited for the rebuild of " + (reading.by() == Reading.By.ANOTHER_INSTANCE
                    ? "another instance (" + page.builtBy() + ")" : "another reader") + ": 0 queries"));
            case REBUILT -> {
                var why = switch (reading.found()) {
                    case MARK -> "Not in the cache (a change had marked it). ";
                    case NOTHING -> "Not in the cache (expired, or nobody had asked yet). ";
                    default -> "";
                };
                var stored = reading.stored() == Reading.Stored.IN_EVERY_COPY ? "; %d copies written".formatted(Copies.COUNT) : "";
                facts.add(new Fact("rebuilt", "%sYou rebuilt it: 1 query, %d rows read instead of %,d reviews%s".formatted(why,
                        2 + page.newest().size(), page.reviews(), stored)));
                if (reading.stored() == Reading.Stored.NEWER_VERSION_EXISTS) {
                    facts.add(new Fact("outdated", "The rebuild read version %d, but %d exists by now: not stored"
                            .formatted(page.version(), reading.newest())));
                } else if (reading.stored() == Reading.Stored.TOOK_TOO_LONG) {
                    facts.add(new Fact("outdated", "The rebuild took so long that there may be a newer version: not stored"));
                }
            }
        }
        return facts;
    }

    static List<Fact> of(String what, Changes.Saved<?> saved) {
        return List.of(saved.marked()
                ? new Fact("marked", "%s saved as version %d. %d of %d copies marked; the next reader rebuilds the page"
                        .formatted(what, saved.version(), Copies.COUNT, Copies.COUNT))
                : new Fact("noted", "%s saved as version %d. Redis didn't answer: noted, will be done within seconds"
                        .formatted(what, saved.version())));
    }
}
