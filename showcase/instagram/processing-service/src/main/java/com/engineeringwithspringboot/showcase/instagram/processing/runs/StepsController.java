package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.processing.web.Caller;
import com.engineeringwithspringboot.showcase.instagram.processing.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Processing")
class StepsController {

    private final Runs runs;

    StepsController(Runs runs) {
        this.runs = runs;
    }

    @GetMapping("/api/drafts/{draftId}/steps")
    @Operation(operationId = "steps", summary = "How far processing is",
            description = "For the draft's owner. 404: there is no run (yet), or it isn't yours.")
    @MayAnswer({Code.NOT_FOUND, Code.TEMPORAL_UNAVAILABLE})
    Steps steps(@Caller String caller, @PathVariable UUID draftId) {
        return runs.look(draftId)
                .filter(seen -> caller.equals(seen.view().ownerId()))        // null until post-service has said whose it is
                .map(Steps::of)
                .orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }
}
