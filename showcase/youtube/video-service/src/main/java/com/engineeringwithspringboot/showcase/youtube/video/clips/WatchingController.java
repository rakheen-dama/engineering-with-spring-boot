package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Bench;
import com.engineeringwithspringboot.showcase.youtube.video.people.People;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.NotFound;
import com.engineeringwithspringboot.showcase.youtube.video.support.Page;
import com.engineeringwithspringboot.showcase.youtube.video.web.Caller;
import com.engineeringwithspringboot.showcase.youtube.video.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WatchingController {

    private static final int ON_THE_SHELF = 12;

    record ShelfBench(Bench bench, List<ClipCard> clips,
                      @Schema(nullable = true, description = "for /api/benches/{bench}/clips") String nextCursor) {
    }

    record Shelf(List<ShelfBench> benches) {
    }

    record Watch(@Schema(format = "uri", description = "the playlist that lists all qualities, at the edge. A permission: "
                         + "never logged or shown") String playlistUrl,
                 Instant expiresAt, double lengthSeconds,
                 @Schema(description = "false: the source had none") boolean sound,
                 @Schema(description = "the largest first") List<Quality> qualities) {
    }

    private final Clips clips;
    private final ClipReader reader;
    private final Views views;
    private final Addresses addresses;
    private final People people;

    WatchingController(Clips clips, ClipReader reader, Views views, Addresses addresses, People people) {
        this.clips = clips;
        this.reader = reader;
        this.views = views;
        this.addresses = addresses;
        this.people = people;
    }

    @Operation(operationId = "shelf", summary = "The benches that have ready clips, each with its newest 12",
            description = "The bench with the newest clip first. Looking at the shelf starts no viewing")
    @GetMapping("/api/shelf")
    Shelf shelf(@Caller Person person) {
        return new Shelf(clips.shelf(ON_THE_SHELF).stream().map(shelved -> new ShelfBench(shelved.bench(),
                shelved.clips().items().stream().map(views::card).toList(), shelved.clips().nextCursor())).toList());
    }

    @Operation(operationId = "benchClips", summary = "One bench's ready clips, in pages")
    @Problems({400, 404})
    @GetMapping("/api/benches/{bench}/clips")
    Page<ClipCard> benchClips(@Caller Person person, @PathVariable @Pattern(regexp = "^[a-z0-9-]{1,40}$") String bench,
                              @RequestParam(defaultValue = "12") @Min(1) @Max(50) int limit,
                              @RequestParam(required = false) @Size(max = 200) String cursor) {
        var maker = people.atBench(bench).orElseThrow(() -> new NotFound("there is no such bench"));
        return clips.ready(maker.bench(), maker.id(), cursor, limit).map(views::card);
    }

    @Operation(operationId = "clip", summary = "One clip",
            description = "Ready clips for everybody, the others for their maker only. Starts no viewing")
    @Problems(404)
    @GetMapping("/api/clips/{id}")
    ClipView clip(@Caller Person person, @PathVariable String id) {
        return views.one(person, reader.shownTo(person, ClipId.of(id)));
    }

    @Operation(operationId = "watch", summary = "A signed address to play it from, valid 6 hours",
            description = "Asked when the clip is opened, and again when the edge answers 403 or 410. Starts no viewing. Ready "
                    + "clips only, also for their maker")
    @Problems(404)
    @GetMapping("/api/clips/{id}/watch")
    Watch watch(@Caller Person person, @PathVariable String id) {
        var clip = reader.ready(ClipId.of(id));
        var expires = Instant.now().plus(Addresses.VALID).truncatedTo(ChronoUnit.SECONDS);
        return new Watch(addresses.of(clip.id(), clip.published().playlist(), expires), expires, clip.lengthSeconds(),
                clip.published().sound(), clip.published().qualities());
    }
}
