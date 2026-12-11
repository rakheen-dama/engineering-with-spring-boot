package com.engineeringwithspringboot.dynamodb.messages;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/chats/{chatId}/messages")
class MessageController {

    record NewMessage(String userId, String text, int attachments) {
    }

    private final Map<String, ChatMessages> strategies;

    MessageController(Map<String, ChatMessages> strategies) {
        this.strategies = strategies;
    }

    @PostMapping
    ResponseEntity<Message> post(@PathVariable String chatId, @RequestParam(defaultValue = "uuidv7-key") String strategy,
                                 @RequestBody NewMessage body) {
        var posted = pick(strategies, strategy).post(chatId, body.userId(), body.text(), body.attachments());
        return CostHeaders.write(Capacity.units(posted.consumed()), posted.message());
    }

    @GetMapping
    ResponseEntity<List<Message>> newest(@PathVariable String chatId, @RequestParam(defaultValue = "20") int limit) {
        return CostHeaders.read(strategies.get("uuidv7-key").newest(chatId, limit));
    }
}
