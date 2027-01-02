package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.stores.StoreWatch;
import com.engineeringwithspringboot.showcase.instagram.follow.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * The five people one can act as, and The Gallery's 60 followers (contracts/README.md, "The people"). Put in at the start, again until it
 * works. What is there stays as it is, so nothing that a visitor did is undone.
 */
@Component
@ConditionalOnBooleanProperty("follow.demo-people")
class DemoPeople {

    private static final Logger log = LoggerFactory.getLogger(DemoPeople.class);
    private static final int FANS = 60;
    private static final Map<String, String> LISTED = new LinkedHashMap<>();

    static {
        LISTED.put("ana", "Ana");
        LISTED.put("ben", "Ben");
        LISTED.put("cleo", "Cleo");
        LISTED.put("dan", "Dan");
        LISTED.put("the-gallery", "The Gallery");
    }

    private final Tables tables;
    private final Accounts accounts;
    private final People people;
    private boolean done;

    DemoPeople(Tables tables, Accounts accounts, People people) {
        this.tables = tables;
        this.accounts = accounts;
        this.people = people;
    }

    @Scheduled(fixedDelay = 500)
    void putIn() {
        if (done || !tables.there()) {
            return;
        }
        try {
            LISTED.forEach((id, name) -> accounts.open(id, name, true));
            for (int i = 1; i <= FANS; i++) {
                var fan = "fan-%02d".formatted(i);
                accounts.open(fan, "Fan " + i, false);
                people.follow(fan, "the-gallery");
            }
            done = true;
            log.info("the demo's people are here");
        } catch (SdkException e) {
            if (!StoreWatch.away(e)) {                                  // StoreWatch has said the other
                log.error("the demo's people can't be put in", e);
            }
        } catch (Refused busy) {
            // again in a moment
        }
    }
}
