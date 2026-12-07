package com.engineeringwithspringboot.scalingwrites.web;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.PostCatalog;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Episodes 1-5 and 8: likes and views, with {@code ?strategy=}. */
@RestController
@RequestMapping("/posts")
class EngagementController {

    record NewPost(long userId, String content) {
    }

    record Created(long id) {
    }

    record Written(WriteResult result) {
    }

    record Counts(long postId, long likes, long views) {
    }

    private final Map<String, EngagementStrategy> strategies;
    private final PostCatalog catalog;

    EngagementController(Map<String, EngagementStrategy> strategies, PostCatalog catalog) {
        this.strategies = strategies;
        this.catalog = catalog;
    }

    @PostMapping
    ResponseEntity<Created> create(@RequestBody NewPost post) {
        return ResponseEntity.status(HttpStatus.CREATED).body(new Created(catalog.create(post.userId(), post.content())));
    }

    @PostMapping("/{id}/likes")
    ResponseEntity<Written> like(@PathVariable long id, @RequestParam String strategy) {
        return written(Strategies.pick(strategies, strategy).like(id));
    }

    @PostMapping("/{id}/views")
    ResponseEntity<Written> view(@PathVariable long id, @RequestParam String strategy) {
        return written(Strategies.pick(strategies, strategy).view(id));
    }

    @GetMapping("/{id}")
    Counts counts(@PathVariable long id, @RequestParam String strategy) {
        var s = Strategies.pick(strategies, strategy);
        return new Counts(id, s.likes(id), s.views(id));
    }

    /** 200 = in Postgres now; 202 = queued (or, for a view, deliberately dropped: see the body). */
    private static ResponseEntity<Written> written(WriteResult result) {
        var status = result == WriteResult.STORED ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(new Written(result));
    }
}
