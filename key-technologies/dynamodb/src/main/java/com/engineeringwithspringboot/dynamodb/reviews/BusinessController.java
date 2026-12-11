package com.engineeringwithspringboot.dynamodb.reviews;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.reviews.Businesses.Business;
import com.engineeringwithspringboot.dynamodb.reviews.Businesses.Review;
import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/businesses/{id}")
class BusinessController {

    record NewBusiness(String name, String city) {
    }

    record NewReview(String author, int stars, String text) {
    }

    private final Map<String, Businesses> strategies;

    BusinessController(Map<String, Businesses> strategies) {
        this.strategies = strategies;
    }

    @PutMapping
    void create(@PathVariable String id, @RequestParam String strategy, @RequestBody NewBusiness body) {
        pick(strategies, strategy).create(new Business(id, body.name(), body.city()));
    }

    @PostMapping("/reviews")
    ResponseEntity<Void> addReview(@PathVariable String id, @RequestParam String strategy, @RequestBody NewReview body) {
        return CostHeaders.write(pick(strategies, strategy).addReview(id, body.author(), body.stars(), body.text()), null);
    }

    @GetMapping
    ResponseEntity<Business> header(@PathVariable String id, @RequestParam String strategy) {
        var read = pick(strategies, strategy).header(id);
        return read.value().isEmpty() ? ResponseEntity.notFound().build() : CostHeaders.read(read.map(found -> found.orElseThrow()));
    }

    @GetMapping("/reviews")
    ResponseEntity<List<Review>> reviews(@PathVariable String id, @RequestParam String strategy,
                                         @RequestParam(defaultValue = "20") int limit) {
        return CostHeaders.read(pick(strategies, strategy).reviews(id, limit));
    }
}
