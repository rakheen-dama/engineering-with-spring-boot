package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.Page;
import com.engineeringwithspringboot.showcase.youtube.video.web.Caller;
import com.engineeringwithspringboot.showcase.youtube.video.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OwnClipsController {

    private final Clips clips;
    private final Views views;

    OwnClipsController(Clips clips, Views views) {
        this.clips = clips;
        this.views = views;
    }

    @Operation(operationId = "ownClips", summary = "The caller's own clips, whatever their status",
            description = "Without discarded ones")
    @Problems({400, 403})
    @GetMapping("/api/bench/clips")
    Page<ClipView> ownClips(@Caller(maker = true) Person maker,
                            @RequestParam(defaultValue = "12") @Min(1) @Max(50) int limit,
                            @RequestParam(required = false) @Size(max = 200) String cursor) {
        var page = clips.own(maker.id(), cursor, limit);
        return new Page<>(views.own(page.items()), page.nextCursor());
    }
}
