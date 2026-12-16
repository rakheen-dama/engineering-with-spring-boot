package com.engineeringwithspringboot.youtube.video.progress;

import com.engineeringwithspringboot.youtube.video.web.ApiErrors.BadRequest;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Resume where you left off (episode 9). A player starts a viewing ({@code POST .../sessions}: where to resume, and a
 * session number), then reports its position every few seconds ({@code PUT}), numbering its reports. The viewer is
 * named by the {@code X-Viewer-Id} header: this design has no user accounts.
 */
@RestController
@RequestMapping("/me/progress/{videoId}")
class ProgressController {

    private static final Pattern VIEWER = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final long EXACT = (1L << 53) - 1;

    record Viewing(long session, double positionSeconds) {
    }

    record Report(long session, long seq, double positionSeconds) {
    }

    private final ProgressStore store;
    private final ProgressTable table;

    ProgressController(ProgressStore store, ProgressTable table) {
        this.store = store;
        this.table = table;
    }

    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    Viewing start(@RequestHeader("X-Viewer-Id") String viewer, @PathVariable UUID videoId) {
        var resume = store.read(checked(viewer), videoId).map(Position::positionSeconds).orElse(0.0);
        return new Viewing(table.nextSession(), resume);
    }

    @PutMapping
    Map<String, Boolean> report(@RequestHeader("X-Viewer-Id") String viewer, @PathVariable UUID videoId,
                                @RequestBody Report report) {
        // Up to 2^53 - 1: Redis's Lua compares numbers as doubles, exact only that far (SQL compares bigints).
        if (report.session() < 1 || report.session() > EXACT || report.seq() < 0 || report.seq() > EXACT
                || !(report.positionSeconds() >= 0) || Double.isInfinite(report.positionSeconds())) {
            throw new BadRequest("session 1 to 2^53-1, seq 0 to 2^53-1, positionSeconds >= 0");
        }
        boolean applied = store.report(checked(viewer), videoId,
                new Position(report.session(), report.seq(), report.positionSeconds()));
        return Map.of("applied", applied);
    }

    private static String checked(String viewer) {
        if (!VIEWER.matcher(viewer).matches()) {
            throw new BadRequest("X-Viewer-Id: 1 to 64 of A-Z, a-z, 0-9, '_' and '-'");
        }
        return viewer;
    }
}
