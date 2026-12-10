package com.engineeringwithspringboot.datamodeling.copies;

import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.web.Params;
import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Episode 4's endpoints, under {@code /copies}. */
@RestController
class SellerNamesController {

    private final Map<String, SellerNames> options;
    private final Cost cost;

    SellerNamesController(Map<String, SellerNames> options, Cost cost) {
        this.options = options;
        this.cost = cost;
    }

    /** A seller with {@code listings} listings. */
    @PostMapping("/copies/sellers")
    Map<String, Long> seller(@RequestParam String strategy, @RequestParam String name,
                             @RequestParam(defaultValue = "500") int listings) {
        var names = Strategies.pick(options, strategy);
        Params.seed("listings", listings);
        long id = names.createSeller(name);
        for (int i = 1; i <= listings; i++) names.createListing(id, "Listing " + i);
        return Map.of("id", id);
    }

    @PutMapping("/copies/sellers/{id}/name")
    Map<String, Long> rename(@RequestParam String strategy, @PathVariable long id, @RequestParam String name) {
        var names = Strategies.pick(options, strategy);
        var rename = cost.of(names.schema(), () -> names.rename(id, name));
        return Map.of("rowsWritten", rename.rowsWritten(), "walBytes", rename.walBytes());
    }

    @GetMapping("/copies/sellers/{id}/listings")
    List<SellerNames.Card> cards(@RequestParam String strategy, @PathVariable long id) {
        return Strategies.pick(options, strategy).cards(id);
    }
}
