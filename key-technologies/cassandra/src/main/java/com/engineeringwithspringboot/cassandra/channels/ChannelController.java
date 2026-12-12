package com.engineeringwithspringboot.cassandra.channels;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.web.Limits;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Episode 9. Channels and messages get Snowflake ids from the app's clock. */
@RestController
@RequestMapping("/channels")
class ChannelController {

    record NewMessage(long authorId, String content) {
    }

    private final Map<String, ChannelHistory> strategies;
    private final InstantSource clock;

    ChannelController(Map<String, ChannelHistory> strategies, InstantSource clock) {
        this.strategies = strategies;
        this.clock = clock;
    }

    /** A new channel's id: the Snowflake of now. Nothing is stored until a message is. */
    @PostMapping
    long create() {
        return Snowflake.at(clock.instant());
    }

    @PostMapping("/{channelId}/history")
    ChannelMessage post(@PathVariable long channelId, @RequestParam(defaultValue = "channel-bucket") String strategy,
                        @RequestBody NewMessage body) {
        var message = new ChannelMessage(channelId, Snowflake.at(clock.instant()), body.authorId(), body.content());
        pick(strategies, strategy).store(List.of(message));
        return message;
    }

    /** For the k6 sweep: a made-up channel {@code days} old, imported; returns its id. */
    @PostMapping("/synthetic")
    long importSynthetic(@RequestParam(defaultValue = "channel-bucket") String strategy,
                         @RequestParam int days, @RequestParam(defaultValue = "250") int perDay) {
        if (days < 1 || days > 400 || perDay < 1 || perDay > 2_000) {
            throw new IllegalArgumentException("days must be 1-400 and perDay 1-2000");
        }
        var messages = SyntheticHistory.channel(clock.instant(), days, perDay);
        pick(strategies, strategy).store(messages);
        return messages.getFirst().channelId();
    }

    @GetMapping("/{channelId}/history")
    List<ChannelMessage> page(@PathVariable long channelId, @RequestParam(defaultValue = "channel-bucket") String strategy,
                              @RequestParam(required = false) Long before, @RequestParam(defaultValue = "50") int limit) {
        return pick(strategies, strategy).page(channelId, before, Limits.page(limit));
    }
}
