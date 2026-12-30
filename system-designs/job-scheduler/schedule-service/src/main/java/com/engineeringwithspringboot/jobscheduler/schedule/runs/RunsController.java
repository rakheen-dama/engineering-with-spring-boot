package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** "How are my jobs doing?" */
@RestController
class RunsController {

    record RunView(String runId, String jobId, String task, Instant due, RunStatus status, int attempt, String error) {
    }

    record RunsPage(List<RunView> runs, String next) {
    }

    private static final int MOST = 100;

    private final UserRuns runs;

    RunsController(UserRuns runs) {
        this.runs = runs;
    }

    @GetMapping("/v1/runs")
    RunsPage runs(@RequestHeader("X-User-Id") String user, @RequestParam(required = false) RunStatus status,
                  @RequestParam(required = false) String before, @RequestParam(defaultValue = "20") int size) {
        if (size < 1 || size > MOST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "size: 1 to " + MOST);
        }
        var page = runs.page(user, status, before == null || before.isEmpty() ? null : before, size);
        return new RunsPage(page.runs().stream().map(r -> new RunView(r.id(), r.jobId(), r.task(), r.due(), r.status(),
                r.attempt(), r.error())).toList(), page.next());
    }
}
