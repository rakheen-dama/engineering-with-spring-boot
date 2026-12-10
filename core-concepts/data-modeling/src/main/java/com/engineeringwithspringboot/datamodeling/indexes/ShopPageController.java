package com.engineeringwithspringboot.datamodeling.indexes;

import com.engineeringwithspringboot.datamodeling.db.Explain;
import com.engineeringwithspringboot.datamodeling.web.Params;
import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /indexes/sellers/{id}/listings?strategy=}, and {@code .../plan} for what Postgres did to answer it. */
@RestController
class ShopPageController {

    private final Map<String, ShopPage> options;
    private final Explain explain;

    ShopPageController(Map<String, ShopPage> options, Explain explain) {
        this.options = options;
        this.explain = explain;
    }

    @GetMapping("/indexes/sellers/{id}/listings")
    List<ShopPage.Listing> newest(@PathVariable long id, @RequestParam String strategy,
                                  @RequestParam(defaultValue = "20") int limit) {
        var query = Strategies.pick(options, strategy).newest(id, Params.page(limit));
        return explain.statement(query).query(ShopPage.Listing.class).list();
    }

    @GetMapping("/indexes/sellers/{id}/listings/plan")
    Map<String, Object> plan(@PathVariable long id, @RequestParam String strategy,
                             @RequestParam(defaultValue = "20") int limit) {
        var plan = explain.plan(Strategies.pick(options, strategy).newest(id, Params.page(limit)));
        return Map.of("rowsRead", plan.rowsRead("listings"), "sorted", plan.has("Sort"), "plan", plan.toString());
    }
}
