package com.engineeringwithspringboot.dynamodb.byuser;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class SentMessagesController {

    private final Map<String, SentMessages> strategies;

    SentMessagesController(Map<String, SentMessages> strategies) {
        this.strategies = strategies;
    }

    @GetMapping("/users/{userId}/messages")
    ResponseEntity<List<Message>> sentBy(@PathVariable String userId, @RequestParam String strategy) {
        return CostHeaders.read(pick(strategies, strategy).sentBy(userId));
    }
}
