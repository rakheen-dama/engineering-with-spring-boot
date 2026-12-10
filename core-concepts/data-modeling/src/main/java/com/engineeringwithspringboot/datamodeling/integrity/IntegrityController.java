package com.engineeringwithspringboot.datamodeling.integrity;

import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Episode 2's endpoints, under {@code /integrity}. */
@RestController
class IntegrityController {

    private final Map<String, Integrity> options;

    IntegrityController(Map<String, Integrity> options) {
        this.options = options;
    }

    @PostMapping("/integrity/users")
    Map<String, Long> user(@RequestParam String strategy, @RequestParam String name) {
        return Map.of("id", Strategies.pick(options, strategy).createUser(name));
    }

    @PostMapping("/integrity/listings")
    Map<String, Long> listing(@RequestParam String strategy, @RequestParam long sellerId, @RequestParam String title,
                              @RequestParam int priceCents) {
        return Map.of("id", Strategies.pick(options, strategy).createListing(sellerId, title, priceCents));
    }

    @PostMapping("/integrity/listings/{id}/favourites")
    Map<String, Integrity.Outcome> favourite(@RequestParam String strategy, @PathVariable long id, @RequestParam long userId) {
        return Map.of("outcome", Strategies.pick(options, strategy).favourite(userId, id));
    }

    @ExceptionHandler(Integrity.Refused.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
    Map<String, String> refused(Integrity.Refused e) {
        return Map.of("refused", e.getMessage());
    }
}
