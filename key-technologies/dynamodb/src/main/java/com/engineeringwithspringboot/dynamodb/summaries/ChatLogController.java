package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.summaries.ChatSummaries.Summary;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class ChatLogController {

    record NewMessage(String userId, String text) {
    }

    private final Map<String, ChatLog> strategies;
    private final ChatSummaries summaries;
    private final StreamProjector projector;

    ChatLogController(Map<String, ChatLog> strategies, ChatSummaries summaries, StreamProjector projector) {
        this.strategies = strategies;
        this.summaries = summaries;
        this.projector = projector;
    }

    @PostMapping("/chat-log/{chatId}/messages")
    Message post(@PathVariable String chatId, @RequestParam String strategy, @RequestBody NewMessage body) {
        return pick(strategies, strategy).post(chatId, body.userId(), body.text());
    }

    @GetMapping("/chat-summaries/{chatId}")
    ResponseEntity<Summary> summary(@PathVariable String chatId) {
        return ResponseEntity.of(summaries.summary(chatId));
    }

    @GetMapping("/stream-projector")
    StreamProjector.Stats projector() {
        return projector.stats();
    }
}
