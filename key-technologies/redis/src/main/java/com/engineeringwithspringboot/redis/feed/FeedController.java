package com.engineeringwithspringboot.redis.feed;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/feed")
class FeedController {

    private final Map<String, Feed> feeds;

    FeedController(Map<String, Feed> feeds) {
        this.feeds = feeds;
    }

    /** Subscribe with redis-cli to watch: SUBSCRIBE orders, or XREAD BLOCK 0 STREAMS feed:orders $. */
    @PostMapping("/{channel}")
    void publish(@PathVariable String channel, @RequestParam String strategy, @RequestBody String text) {
        pick(feeds, strategy).publish(channel, text);
    }
}
