package com.engineeringwithspringboot.cassandra.authors;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.messages.Message;
import com.engineeringwithspringboot.cassandra.web.Limits;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 2. Posts go through {@code /authors/{authorId}/posts} so each strategy writes its own tables. */
@RestController
class AuthorController {

    record NewPost(long channelId, String content) {
    }

    private final Map<String, AuthorHistory> strategies;

    AuthorController(Map<String, AuthorHistory> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/authors/{authorId}/posts")
    Message post(@PathVariable long authorId, @RequestParam(defaultValue = "by-author") String strategy,
                 @RequestBody NewPost body) {
        return pick(strategies, strategy).post(body.channelId(), authorId, body.content());
    }

    @GetMapping("/authors/{authorId}/posts")
    List<Message> latest(@PathVariable long authorId, @RequestParam(defaultValue = "by-author") String strategy,
                         @RequestParam(defaultValue = "10") int limit) {
        return pick(strategies, strategy).latest(authorId, Limits.page(limit));
    }
}
