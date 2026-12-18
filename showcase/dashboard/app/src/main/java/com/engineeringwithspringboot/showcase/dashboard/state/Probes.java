package com.engineeringwithspringboot.showcase.dashboard.state;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what docker, helm, kubectl and k3d print. Pure functions over their output (tested against captured real
 * output), so the state the dashboard shows is whatever the tools say, never something it remembers.
 */
public final class Probes {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Pattern SIZE = Pattern.compile("^\\s*([0-9.]+)\\s*([A-Za-z]*)\\s*$");

    private Probes() {
    }

    public record ComposeProject(String name, String status) {

        /** Compose reports "running(8)", or "exited(4), running(4)" while some containers run. */
        public boolean running() {
            return status.contains("running");
        }
    }

    public record Container(String id, String name, String service, String state, String health) {
    }

    public record Inspected(String name, int restarts, Instant startedAt) {
    }

    public record Memory(Long usedBytes, Long limitBytes) {
    }

    public record Release(String name, String namespace, String status) {
    }

    public record Cluster(String name, int serversRunning, int serversCount) {

        public boolean running() {
            return serversCount > 0 && serversRunning == serversCount;
        }
    }

    public record Pod(String name, String service, String phase, boolean ready, int restarts, Long limitBytes,
                      Instant startedAt) {
    }

    public static List<ComposeProject> composeLs(String out) {
        var result = new ArrayList<ComposeProject>();
        for (var node : rows(out)) {
            result.add(new ComposeProject(text(node, "Name"), text(node, "Status")));
        }
        return result;
    }

    /** {@code docker compose ps --format json}: one JSON object per line (older Compose: one array). */
    public static List<Container> composePs(String out) {
        var result = new ArrayList<Container>();
        for (var node : rows(out)) {
            result.add(new Container(text(node, "ID"), text(node, "Name"), text(node, "Service"), text(node, "State"),
                    text(node, "Health")));
        }
        return result;
    }

    /** {@code docker inspect}: restarts and start time, by container name. */
    public static Map<String, Inspected> inspect(String out) {
        var result = new LinkedHashMap<String, Inspected>();
        for (var node : rows(out)) {
            var name = text(node, "Name").replaceFirst("^/", "");
            var state = node.path("State");
            result.put(name, new Inspected(name, node.path("RestartCount").asInt(0), instant(text(state, "StartedAt"))));
        }
        return result;
    }

    /** {@code docker stats --no-stream --format '{{json .}}'}: memory in use and its limit, by container name. */
    public static Map<String, Memory> stats(String out) {
        var result = new LinkedHashMap<String, Memory>();
        for (var node : rows(out)) {
            var usage = text(node, "MemUsage").split("/");
            result.put(text(node, "Name"), new Memory(bytes(usage[0]), usage.length > 1 ? bytes(usage[1]) : null));
        }
        return result;
    }

    /** {@code docker images --format '{{.Repository}}'}: the repositories present. */
    public static Set<String> images(String out) {
        var result = new LinkedHashSet<String>();
        out.lines().map(String::strip).filter(l -> !l.isEmpty()).forEach(result::add);
        return result;
    }

    public static List<Release> helmList(String out) {
        var result = new ArrayList<Release>();
        for (var node : rows(out)) {
            result.add(new Release(text(node, "name"), text(node, "namespace"), text(node, "status")));
        }
        return result;
    }

    public static Optional<Cluster> k3dCluster(String out, String name) {
        for (var node : rows(out)) {
            if (name.equals(text(node, "name"))) {
                return Optional.of(new Cluster(name, node.path("serversRunning").asInt(0),
                        node.path("serversCount").asInt(0)));
            }
        }
        return Optional.empty();
    }

    /** {@code kubectl get pods -o json}: phase, readiness, restarts and the memory limit of each pod. */
    public static List<Pod> pods(String out) {
        var result = new ArrayList<Pod>();
        var root = parse(out);
        for (var item : root.path("items")) {
            var name = text(item.path("metadata"), "name");
            var service = text(item.path("metadata").path("labels"), "app.kubernetes.io/name");
            var status = item.path("status");
            var ready = false;
            for (var condition : status.path("conditions")) {
                if ("Ready".equals(text(condition, "type"))) {
                    ready = "True".equals(text(condition, "status"));
                }
            }
            var restarts = 0;
            for (var container : status.path("containerStatuses")) {
                restarts += container.path("restartCount").asInt(0);
            }
            Long limit = null;
            for (var container : item.path("spec").path("containers")) {
                var memory = text(container.path("resources").path("limits"), "memory");
                var value = memory.isEmpty() ? null : bytes(memory);
                if (value != null) {
                    limit = (limit == null ? 0 : limit) + value;
                }
            }
            var phase = text(item.path("metadata"), "deletionTimestamp").isEmpty() ? text(status, "phase") : "Terminating";
            result.add(new Pod(name, service, phase, ready, restarts, limit, instant(text(status, "startTime"))));
        }
        return result;
    }

    /** {@code kubectl top pods --no-headers}: "name cpu memory" per line, memory by pod name. */
    public static Map<String, Long> topPods(String out) {
        var result = new LinkedHashMap<String, Long>();
        for (var line : out.lines().toList()) {
            var parts = line.trim().split("\\s+");
            if (parts.length >= 3) {
                result.put(parts[0], bytes(parts[2]));
            }
        }
        return result;
    }

    /** "211.5MiB", "1.2GiB", "384MB", "250Mi", "1Gi", "512k" to bytes; null when it isn't a size. */
    public static Long bytes(String text) {
        if (text == null) {
            return null;
        }
        var m = SIZE.matcher(text);
        if (!m.matches()) {
            return null;
        }
        double value;
        try {
            value = Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (m.group(2).equals("m")) {
            return null;            // Kubernetes' "m" is milli (CPU), not a size
        }
        var unit = m.group(2).toLowerCase(Locale.ROOT);
        double factor = switch (unit) {
            case "", "b" -> 1;
            case "k", "kb" -> 1e3;
            case "ki", "kib" -> 1024;
            case "m", "mb" -> 1e6;
            case "mi", "mib" -> 1024d * 1024;
            case "g", "gb" -> 1e9;
            case "gi", "gib" -> 1024d * 1024 * 1024;
            case "t", "tb" -> 1e12;
            case "ti", "tib" -> 1024d * 1024 * 1024 * 1024;
            default -> -1;
        };
        return factor < 0 ? null : Math.round(value * factor);
    }

    private static List<JsonNode> rows(String out) {
        var text = out == null ? "" : out.strip();
        var result = new ArrayList<JsonNode>();
        if (text.isEmpty()) {
            return result;
        }
        if (text.startsWith("[")) {
            parse(text).forEach(result::add);
            return result;
        }
        for (var line : text.lines().toList()) {
            if (!line.isBlank()) {
                result.add(parse(line));
            }
        }
        return result;
    }

    private static JsonNode parse(String text) {
        try {
            return JSON.readTree(text);
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asString();
    }

    private static Instant instant(String text) {
        if (text.isEmpty() || text.startsWith("0001-")) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
