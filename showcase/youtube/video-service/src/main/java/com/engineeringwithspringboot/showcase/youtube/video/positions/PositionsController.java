package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.clips.ClipCard;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Views;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.positions.LivePositions.Answer;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import com.engineeringwithspringboot.showcase.youtube.video.web.Caller;
import com.engineeringwithspringboot.showcase.youtube.video.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PositionsController {

    private static final long LARGEST = 9007199254740991L;      // the largest whole number that JavaScript keeps exact

    record Report(
            @NotNull @Min(1) @Max(LARGEST) Long viewing,
            @NotNull @Min(1) @Max(LARGEST)
            @Schema(description = "1 for a viewing's first report, then one more for each") Long order,
            @NotNull @Min(0) @Schema(description = "seconds; past the clip's end it is cut to its length") Double position) {
    }

    record Heard(
            @Schema(allowableValues = {"saved", "late", "superseded"}, description = "late: a later report of this viewing "
                    + "was here first. superseded: a newer viewing has reported") String result,
            @Schema(description = "the position that counts now") double position, List<Fact> facts) {
    }

    record Started(@Schema(minimum = "1", description = "larger than every one before it, whoever it was for") long viewing,
                   @Schema(description = "the saved position if it is worth picking up, else 0") double startAt,
                   List<Fact> facts) {
    }

    record PickUp(ClipCard clip, @Schema(description = "seconds") double position, Instant reportedAt) {
    }

    record PickUps(List<PickUp> items, List<Fact> facts) {
    }

    private final Positions positions;
    private final Views views;

    PositionsController(Positions positions, Views views) {
        this.positions = positions;
        this.views = views;
    }

    @Operation(operationId = "positions", summary = "Where the caller left off",
            description = "The caller's clips whose saved position is worth picking up, the one reported last first, at most 12")
    @GetMapping("/api/positions")
    PickUps pickUps(@Caller Person person) {
        var found = positions.pickUps(person);
        return new PickUps(found.items().stream().map(p -> new PickUp(views.card(p.clip()), p.position().seconds(),
                p.position().reportedAt())).toList(), found.facts());
    }

    @Operation(operationId = "startViewing", summary = "A new viewing, and where to start",
            description = "Once each time the caller opens a clip. Changes nothing about the saved position: only a report does")
    @Problems({404, 503})
    @PostMapping("/api/clips/{id}/viewings")
    @ResponseStatus(HttpStatus.CREATED)
    Started startViewing(@Caller Person person, @PathVariable String id) {
        var viewing = positions.open(person, ClipId.of(id));
        return new Started(viewing.number(), viewing.startAt(), viewing.facts());
    }

    @Operation(operationId = "reportPosition", summary = "Where the caller is now",
            description = "Every 5 s while playing, and at every pause, jump and end. 503 positions-unavailable without Redis: "
                    + "nothing was saved, and the next report is the retry")
    @Problems({400, 404, 503})
    @PutMapping("/api/clips/{id}/position")
    Heard reportPosition(@Caller Person person, @PathVariable String id, @Valid @RequestBody Report report) {
        var answer = positions.report(person, ClipId.of(id), report.viewing(), report.order(), report.position());
        return new Heard(answer.result().name().toLowerCase(Locale.ROOT), answer.seconds(), List.of(fact(report, answer)));
    }

    private static Fact fact(Report report, Answer answer) {
        return switch (answer.result()) {
            case LATE -> new Fact("position-late",
                    "report ignored: report %d of this viewing was here first".formatted(answer.order()));
            case SUPERSEDED -> new Fact("position-superseded",
                    "report ignored: viewing %d is newer than %d".formatted(answer.viewing(), report.viewing()));
            default -> new Fact("position-saved", "position saved in Redis; in Postgres within 5 s");
        };
    }
}
