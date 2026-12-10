package com.engineeringwithspringboot.datamodeling.copies;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** ✅ The name is stored once, in sellers. A card joins to it, so it always shows the current name. */
@Component("normalized")
class Normalized implements SellerNames {

    private final JdbcClient jdbc;
    private final WriteGate gate;

    Normalized(JdbcClient jdbc, WriteGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
    }

    @Override
    public long createSeller(String name) {
        return jdbc.sql("INSERT INTO normalized.sellers (name) VALUES (?) RETURNING id").param(name)
                .query(Long.class).single();
    }

    @Override
    public long createListing(long sellerId, String title) {
        gate.beforeWrite("listing");
        return jdbc.sql("INSERT INTO normalized.listings (seller_id, title) VALUES (?, ?) RETURNING id")
                .params(sellerId, title).query(Long.class).single();
    }

    @Override
    public void rename(long sellerId, String name) {
        int updated = jdbc.sql("UPDATE normalized.sellers SET name = ? WHERE id = ?").params(name, sellerId).update();
        if (updated == 0) throw new NotFound("no seller " + sellerId);
    }

    @Override
    public List<Card> cards(long sellerId) {
        return jdbc.sql("""
                SELECT l.id, l.title, s.name AS seller_name
                FROM normalized.listings l JOIN normalized.sellers s ON s.id = l.seller_id
                WHERE l.seller_id = ? ORDER BY l.id
                """).param(sellerId).query(Card.class).list();
    }

    @Override
    public String schema() {
        return "normalized";
    }
}
