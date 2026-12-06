package com.engineeringwithspringboot.contention.inventory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class InventoryItems {

    public record Stats(long itemId, int onHand, int poolRows, int activelyHeld, int claimedUnits) {
    }

    private final JdbcClient jdbc;

    public InventoryItems(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long create(String name, int onHand) {
        return jdbc.sql("insert into inventory_items (name, on_hand) values (:name, :onHand) returning id")
                .param("name", name)
                .param("onHand", onHand)
                .query(Long.class)
                .single();
    }

    public Stats stats(long itemId) {
        return jdbc.sql("""
                        select i.id,
                               i.on_hand,
                               (select count(*) from reservation_units u where u.item_id = i.id)::int as pool_rows,
                               (select coalesce(sum(h.quantity), 0) from holds h
                                 where h.item_id = i.id and h.status = 'active' and h.expires_at > now())::int as actively_held,
                               (select coalesce(sum(h.quantity), 0) from holds h
                                 where h.item_id = i.id and h.status = 'claimed')::int as claimed_units
                        from inventory_items i
                        where i.id = :itemId
                        """)
                .param("itemId", itemId)
                .query((rs, rowNum) -> new Stats(rs.getLong("id"), rs.getInt("on_hand"), rs.getInt("pool_rows"),
                        rs.getInt("actively_held"), rs.getInt("claimed_units")))
                .optional()
                .orElseThrow(() -> new ItemNotFoundException(itemId));
    }
}
