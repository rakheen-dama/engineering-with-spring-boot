package com.engineeringwithspringboot.cdc.warehouse;

import com.engineeringwithspringboot.cdc.Target;
import com.engineeringwithspringboot.cdc.web.Strategies;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 4. {@code ?strategy=} is batch-copy or cdc-history. Products are written through /products. */
@RestController
@RequestMapping("/warehouse")
class WarehouseController {

    record Version(long version, boolean deleted, String name, BigDecimal price) {
    }

    private final Map<String, WarehouseLoad> strategies;
    private final Target target;

    WarehouseController(Map<String, WarehouseLoad> strategies, Target target) {
        this.strategies = strategies;
        this.target = target;
    }

    @PostMapping("/load")
    void load(@RequestParam String strategy) {
        Strategies.pick(strategies, strategy).load();
    }

    @GetMapping("/products/{id}/history")
    List<Version> history(@RequestParam String strategy, @PathVariable long id) {
        return target.warehouse().sql("""
                        SELECT version, deleted, name, price FROM product_history
                        WHERE loaded_by = :by AND product_id = :id ORDER BY version, deleted
                        """)
                .param("by", Strategies.pick(strategies, strategy).name()).param("id", id).query(Version.class).list();
    }
}
