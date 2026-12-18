package com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** People to act as, with their user ids: the only place that gives those out (contracts/README.md, "Who is calling"). */
@Component
public class Switcher {

    public record PersonToActAs(String userId, String handle, String name, String kind, Instant createdAt) {
    }

    private static final int MOST = 50;
    private static final String COLUMNS = "SELECT user_id, handle, name, kind, created_at FROM accounts ";

    private final JdbcClient db;

    Switcher(JdbcClient db) {
        this.db = db;
    }

    /**
     * Newest first, but whoever has exactly this handle before them. Every lunch rush opens forty customers; they are
     * left out unless somebody asks for them.
     *
     * @param beginning of a handle; empty for everyone
     */
    public List<PersonToActAs> people(String beginning) {
        return db.sql(COLUMNS + """
                WHERE kind <> 'wallet' AND starts_with(handle, :beginning)
                  AND (starts_with(:beginning, 'crowd-') OR NOT starts_with(handle, 'crowd-'))
                ORDER BY handle = :beginning DESC, created_at DESC, id DESC LIMIT :most""")
                .param("beginning", beginning).param("most", MOST).query(PersonToActAs.class).list();
    }

    public PersonToActAs person(Account account) {
        return db.sql(COLUMNS + "WHERE id = :id").param("id", account.id()).query(PersonToActAs.class).single();
    }
}
