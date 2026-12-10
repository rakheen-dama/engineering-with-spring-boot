package com.engineeringwithspringboot.datamodeling.keys;

import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.web.Params;
import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /keys/users?strategy=&email=} then {@code POST /keys/change-email?strategy=&from=&to=}. */
@RestController
class KeysController {

    private final Map<String, UserKeys> options;
    private final Cost cost;

    KeysController(Map<String, UserKeys> options, Cost cost) {
        this.options = options;
        this.cost = cost;
    }

    @PostMapping("/keys/users")
    UserKeys.Activity create(@RequestParam String strategy, @RequestParam String email,
                             @RequestParam(defaultValue = "500") int listings,
                             @RequestParam(defaultValue = "200") int reviews) {
        var keys = Strategies.pick(options, strategy);
        keys.createUser(email, email, Params.seed("listings", listings), Params.seed("reviews", reviews));
        return keys.activity(email);
    }

    @PostMapping("/keys/change-email")
    Map<String, Object> changeEmail(@RequestParam String strategy, @RequestParam String from, @RequestParam String to) {
        var keys = Strategies.pick(options, strategy);
        var change = cost.of(keys.schema(), () -> keys.changeEmail(from, to));
        return Map.of("rowsWritten", change.rowsWritten(), "walBytes", change.walBytes(), "activity", keys.activity(to));
    }
}
