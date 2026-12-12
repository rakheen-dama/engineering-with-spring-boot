package com.engineeringwithspringboot.cassandra.messages;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.web.Limits;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/channels/{channelId}/messages")
class MessageController {

    record NewMessage(long authorId, String content) {
    }

    private final Map<String, ChatMessages> strategies;

    MessageController(Map<String, ChatMessages> strategies) {
        this.strategies = strategies;
    }

    @PostMapping
    Message post(@PathVariable long channelId, @RequestParam(defaultValue = "timeuuid-key") String strategy,
                 @RequestBody NewMessage body) {
        return pick(strategies, strategy).post(channelId, body.authorId(), body.content());
    }

    @GetMapping
    List<Message> latest(@PathVariable long channelId, @RequestParam(defaultValue = "timeuuid-key") String strategy,
                         @RequestParam(defaultValue = "20") int limit) {
        return pick(strategies, strategy).latest(channelId, Limits.page(limit));
    }
}
