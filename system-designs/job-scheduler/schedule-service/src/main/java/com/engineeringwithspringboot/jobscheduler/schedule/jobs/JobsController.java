package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.QueueClass;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import java.net.URI;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Create a job, look at one. {@code X-User-Id} is trusted: signing in is not this design's subject (README). */
@RestController
class JobsController {

    /**
     * {@code at} for a time, {@code cron} (and {@code zone}, UTC without one) for a recurring job, neither for now.
     * {@code overlap}: allow (without one) or skip. {@code windowMinutes}: it may start that much later.
     */
    record NewJob(String task, JsonNode parameters, Instant at, String cron, String zone, String overlap,
                  Integer windowMinutes) {
    }

    record JobView(String jobId, String task, JsonNode parameters, Instant at, String cron, String zone,
                   String overlap, long windowMinutes, Instant createdAt) {
    }

    private static final int LONGEST_WINDOW = 1_440;
    private static final int MOST_PARAMETERS = 4_096;
    private static final Duration FURTHEST = Duration.ofDays(3_653);
    private static final Duration CLOCKS_DISAGREE = Duration.ofMinutes(1);

    private final Planner planner;
    private final JobStore jobs;
    private final Timing timing;
    private final Map<String, QueueClass> tasks;
    private final InstantSource clock;
    private final JsonMapper json;

    JobsController(Planner planner, JobStore jobs, Timing timing, ScheduleProperties properties, InstantSource clock,
                   JsonMapper json) {
        this.planner = planner;
        this.jobs = jobs;
        this.timing = timing;
        this.tasks = properties.tasks();
        this.clock = clock;
        this.json = json;
    }

    @PostMapping("/v1/jobs")
    ResponseEntity<JobView> create(@RequestHeader("X-User-Id") String user, @RequestBody NewJob request) {
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        require(request.task() != null && tasks.containsKey(request.task()), "task: one of " + tasks.keySet());
        require(request.parameters() == null || request.parameters().isObject(), "parameters: not an object");
        var parameters = request.parameters() == null ? "{}" : json.writeValueAsString(request.parameters());
        require(parameters.length() <= MOST_PARAMETERS, "parameters: at most 4,096 characters");
        var job = new Job(UUID.randomUUID().toString(), user, request.task(), parameters, schedule(request, now), now);
        planner.created(job);
        return ResponseEntity.created(URI.create("/v1/jobs/" + job.jobId())).body(view(job));
    }

    @GetMapping("/v1/jobs/{jobId}")
    JobView job(@RequestHeader("X-User-Id") String user, @PathVariable String jobId) {
        var job = jobs.find(jobId);
        if (job == null || !job.userId().equals(user)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return view(job);
    }

    private JobSchedule schedule(NewJob request, Instant now) {
        var minutes = request.windowMinutes() == null ? 0 : request.windowMinutes();
        require(minutes >= 0 && minutes <= LONGEST_WINDOW, "windowMinutes: 0 to " + LONGEST_WINDOW);
        require(minutes == 0 || request.at() != null || request.cron() != null, "windowMinutes: only with at or cron");
        require(request.overlap() == null || request.overlap().equals("allow") || request.overlap().equals("skip"),
                "overlap: allow or skip");
        require(request.overlap() == null || request.cron() != null, "overlap: only with cron");
        var window = Duration.ofMinutes(minutes);
        if (request.cron() == null) {
            require(request.zone() == null, "zone: only with cron (at is an instant)");
            require(request.at() == null || request.at().isAfter(now.minus(CLOCKS_DISAGREE)), "at: is in the past");
            require(request.at() == null || request.at().isBefore(now.plus(FURTHEST)), "at: more than ten years ahead");
            boolean ahead = request.at() != null && request.at().isAfter(now);
            return new JobSchedule(ahead ? request.at().truncatedTo(ChronoUnit.MILLIS) : now, null, null,
                    Overlap.ALLOW, window);
        }
        require(request.at() == null, "at and cron: only one of them");
        var fields = request.cron().trim().split("\\s+");
        require(fields.length == 5 || fields.length == 6, "cron: five fields, or six with the seconds first");
        // Unix cron has five fields; Spring's has the seconds in front.
        var cron = (fields.length == 5 ? "0 " : "") + String.join(" ", fields);
        require(CronExpression.isValidExpression(cron), "cron: not a cron expression");
        var zone = request.zone() == null ? "UTC" : request.zone();
        try {
            ZoneId.of(zone);
        } catch (DateTimeException e) {
            require(false, "zone: not a time zone, such as Europe/Berlin");
        }
        var schedule = new JobSchedule(null, cron, zone,
                "skip".equals(request.overlap()) ? Overlap.SKIP : Overlap.ALLOW, window);
        require(timing.onTheDot(schedule, now) != null, "cron: never due");
        return schedule;
    }

    private JobView view(Job job) {
        var schedule = job.schedule();
        return new JobView(job.jobId(), job.task(), json.readTree(job.parameters()), schedule.at(), schedule.cron(),
                schedule.zone(), schedule.overlap().name().toLowerCase(Locale.ROOT), schedule.window().toMinutes(),
                job.createdAt());
    }

    private static void require(boolean condition, String otherwise) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
        }
    }
}
