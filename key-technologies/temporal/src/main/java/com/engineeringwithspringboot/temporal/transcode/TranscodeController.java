package com.engineeringwithspringboot.temporal.transcode;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class TranscodeController {

    private final Map<String, TranscodeStrategy> strategies;

    TranscodeController(Map<String, TranscodeStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/videos/{videoId}/transcode")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> transcode(@PathVariable String videoId, @RequestParam(defaultValue = "8") int segments,
                                  @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).transcode(videoId, segments));
    }
}
