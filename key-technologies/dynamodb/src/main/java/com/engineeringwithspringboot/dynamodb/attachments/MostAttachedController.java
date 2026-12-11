package com.engineeringwithspringboot.dynamodb.attachments;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class MostAttachedController {

    private final Map<String, MostAttached> strategies;

    MostAttachedController(Map<String, MostAttached> strategies) {
        this.strategies = strategies;
    }

    @GetMapping("/chats/{chatId}/most-attached")
    ResponseEntity<List<Message>> top(@PathVariable String chatId, @RequestParam String strategy,
                                      @RequestParam(defaultValue = "3") int k) {
        return CostHeaders.read(pick(strategies, strategy).top(chatId, k));
    }
}
