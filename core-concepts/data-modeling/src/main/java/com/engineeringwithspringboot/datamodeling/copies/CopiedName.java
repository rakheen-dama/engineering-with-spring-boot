package com.engineeringwithspringboot.datamodeling.copies;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * ❌ The seller's name is copied into every listing, so a card needs no join. A rename has to rewrite every copy,
 * and a listing written during a rename can keep the old name: it read the name before the rename committed, and
 * the rename's UPDATE could not see a row that didn't exist yet. The transaction doesn't prevent that.
 */
@Component("copied-name")
class CopiedName implements SellerNames {

    private final JdbcClient jdbc;
    private final WriteGate gate;

    CopiedName(JdbcClient jdbc, WriteGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
    }

    @Override
    public long createSeller(String name) {
        return jdbc.sql("INSERT INTO copied_name.sellers (name) VALUES (?) RETURNING id").param(name)
                .query(Long.class).single();
    }

    @Override
    @Transactional
    public long createListing(long sellerId, String title) {
        String name = jdbc.sql("SELECT name FROM copied_name.sellers WHERE id = ?").param(sellerId)
                .query(String.class).single();
        gate.beforeWrite("listing");
        return jdbc.sql("INSERT INTO copied_name.listings (seller_id, seller_name, title) VALUES (?, ?, ?) RETURNING id")
                .params(sellerId, name, title).query(Long.class).single();
    }

    @Override
    @Transactional
    public void rename(long sellerId, String name) {
        int updated = jdbc.sql("UPDATE copied_name.sellers SET name = ? WHERE id = ?").params(name, sellerId).update();
        if (updated == 0) throw new NotFound("no seller " + sellerId);
        jdbc.sql("UPDATE copied_name.listings SET seller_name = ? WHERE seller_id = ?").params(name, sellerId).update();
    }

    @Override
    public List<Card> cards(long sellerId) {
        return jdbc.sql("SELECT id, title, seller_name FROM copied_name.listings WHERE seller_id = ? ORDER BY id")
                .param(sellerId).query(Card.class).list();
    }

    @Override
    public String schema() {
        return "copied_name";
    }
}
