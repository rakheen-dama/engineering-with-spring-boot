package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.support.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Processing")
class StepsController {

    private final Runs runs;
    private final Repeats repeats;

    StepsController(Runs runs, Repeats repeats) {
        this.runs = runs;
        this.repeats = repeats;
    }

    @GetMapping("/api/clips/{id}/steps")
    @Operation(operationId = "steps", summary = "How far processing is, live",
            description = "For the clip's maker, while the clip is being processed. 404: there is no run yet, or it isn't yours.")
    Steps steps(@PathVariable UUID id, @RequestHeader("X-User-Id") String userId) {
        return runs.look(id)
                .filter(seen -> userId.equals(seen.view().owner()))        // null until video-service has said whose it is
                .map(seen -> Steps.of(seen, repeats.of(id)))
                .orElseThrow(() -> new NotFound("there is no such run"));
    }
}
