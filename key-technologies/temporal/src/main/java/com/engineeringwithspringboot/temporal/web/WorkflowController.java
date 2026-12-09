package com.engineeringwithspringboot.temporal.web;

import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.TemporalStore;
import io.temporal.api.enums.v1.TaskQueueType;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What Temporal reports about any workflow, for curl and the k6 scripts. */
@RestController
class WorkflowController {

    private final TemporalReports reports;
    private final TemporalStore store;

    WorkflowController(TemporalReports reports, TemporalStore store) {
        this.reports = reports;
        this.store = store;
    }

    /** Event types in order, e.g. WorkflowExecutionStarted, WorkflowTaskScheduled, ... */
    @GetMapping("/workflows/{id}/history")
    List<String> history(@PathVariable String id) {
        return reports.history(id).stream().map(e -> e.getEventId() + " " + e.getEventType().name().replace("EVENT_TYPE_", "")).toList();
    }

    /** Matching's approximate backlog: tasks waiting for a worker to poll them (type: workflow or activity). */
    @GetMapping("/task-queues/{name}/backlog")
    Map<String, Long> backlog(@PathVariable String name, @RequestParam(defaultValue = "activity") String type) {
        var queueType = type.equals("workflow") ? TaskQueueType.TASK_QUEUE_TYPE_WORKFLOW : TaskQueueType.TASK_QUEUE_TYPE_ACTIVITY;
        return Map.of("backlog", reports.backlog(name, queueType));
    }

    @GetMapping("/workflows/{id}")
    Map<String, Object> describe(@PathVariable String id) {
        var info = reports.describe(id).getWorkflowExecutionInfo();
        return Map.of(
                "status", info.getStatus().name(),
                "historyLength", info.getHistoryLength(),
                "historySizeBytes", info.getHistorySizeBytes(),
                "shard", store.shardOf(id));
    }
}
