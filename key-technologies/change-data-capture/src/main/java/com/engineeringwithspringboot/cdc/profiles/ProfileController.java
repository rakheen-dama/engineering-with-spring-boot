package com.engineeringwithspringboot.cdc.profiles;

import com.engineeringwithspringboot.cdc.web.Strategies;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 7. {@code ?strategy=} is cdc-invalidate, write-invalidate or ttl. */
@RestController
@RequestMapping("/profiles")
class ProfileController {

    private final Profiles profiles;
    private final Map<String, ProfileCache> strategies;

    ProfileController(Profiles profiles, Map<String, ProfileCache> strategies) {
        this.profiles = profiles;
        this.strategies = strategies;
    }

    @PostMapping
    Map<String, Long> create(@RequestParam String name) {
        return Map.of("id", profiles.create(name));
    }

    @PutMapping("/{id}")
    void rename(@RequestParam String strategy, @PathVariable long id, @RequestParam String name) {
        Strategies.pick(strategies, strategy).rename(id, name);
    }

    @GetMapping("/{id}")
    Map<String, String> get(@RequestParam String strategy, @PathVariable long id) {
        return Map.of("displayName", Strategies.pick(strategies, strategy).displayName(id));
    }
}
