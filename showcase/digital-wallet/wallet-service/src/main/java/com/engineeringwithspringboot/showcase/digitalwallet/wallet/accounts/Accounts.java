package com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Ids;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** People's and shops' accounts. What they hold is {@code ledger.Balances}' business. */
@Component
public class Accounts {

    private static final String COLUMNS = "SELECT id, kind, user_id, handle, name, parts FROM accounts ";

    private final JdbcClient db;

    Accounts(JdbcClient db) {
        this.db = db;
    }

    /** Opens an account with nothing in it; empty when the handle is taken. */
    @Transactional
    public Optional<Account> open(Kind kind, String handle, String name) {
        var account = new Account(Ids.next("acc_"), kind, Ids.next("usr_"), handle, name,
                kind == Kind.SHOP ? Account.SPLIT : 1);
        var opened = db.sql("""
                INSERT INTO accounts (id, kind, user_id, handle, name, parts)
                VALUES (:id, :kind, :user, :handle, :name, :parts) ON CONFLICT (handle) DO NOTHING""")
                .param("id", account.id()).param("kind", kind.name().toLowerCase(Locale.ROOT))
                .param("user", account.userId()).param("handle", handle).param("name", name)
                .param("parts", account.parts()).update();
        if (opened == 0) {
            return Optional.empty();
        }
        db.sql("INSERT INTO balances (account_id, part) SELECT :id, part FROM generate_series(1, :parts) AS part")
                .param("id", account.id()).param("parts", account.parts()).update();
        return Optional.of(account);
    }

    public Optional<Account> ofUser(String userId) {
        return db.sql(COLUMNS + "WHERE user_id = :user").param("user", userId).query(Accounts::read).optional();
    }

    public Optional<Account> withHandle(String handle) {
        return db.sql(COLUMNS + "WHERE handle = :handle").param("handle", handle).query(Accounts::read).optional();
    }

    public Optional<Account> withId(String id) {
        return db.sql(COLUMNS + "WHERE id = :id").param("id", id).query(Accounts::read).optional();
    }

    private static Account read(ResultSet row, int number) throws SQLException {
        return new Account(row.getString("id"), Kind.valueOf(row.getString("kind").toUpperCase(Locale.ROOT)),
                row.getString("user_id"), row.getString("handle"), row.getString("name"), row.getInt("parts"));
    }
}
