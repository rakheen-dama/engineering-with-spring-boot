package com.engineeringwithspringboot.showcase.instagram.contracts;

import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.SERVICES;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.all;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.config;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.paths;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.read;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.section;
import static com.engineeringwithspringboot.showcase.instagram.contracts.Contracts.yaml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** The tables of the contracts against the services' code and config, and against compose.yaml. */
class SkeletonTest {

    /** feed-service is one image in two containers. */
    private static final List<String> CONTAINERS =
            List.of("gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service");

    /** Once the gateway has its routes: each public path is in them, and nothing else is. */
    @Test
    void everyPublicPathIsRouted() throws IOException {
        var routes = Files.readString(Path.of("../gateway/src/main/java/com/engineeringwithspringboot/showcase/instagram/gateway/Routes.java"));
        assumeTrue(routes.contains("\"/api/feed\""), "the gateway has no routes yet");
        var own = Set.of("/api/meta", "/api/system/health");
        var published = paths("public-api").keySet();
        assertThat(published).filteredOn(path -> !own.contains(path)).allSatisfy(path -> assertThat(routes).contains("\"" + path + "\""));
        assertThat(all("\"(/(?!v3/api-docs|api/docs/)[^\"]*)\"", routes).stream().map(m -> m.group(1)))
                .isNotEmpty().allSatisfy(route -> assertThat(published).contains(route));
    }

    /** Each code a service can answer is in the table, with its status, its text, and this service among those it comes from. */
    @Test
    void everyCodeOfTheServicesIsInTheTable() throws IOException {
        var rows = new TreeMap<String, String>();
        all("^\\| `([a-z-]+)` \\| [45]\\d\\d \\|.*$", section("README.md", "## Error codes")).forEach(m -> rows.put(m.group(1), m.group()));
        var seen = new TreeSet<String>();
        for (var service : SERVICES) {
            for (var file : sources(service)) {
                var source = Files.readString(file);
                for (var code : all("^\\s+([A-Z_]+)\\(HttpStatus\\.([A-Z_]+),\\s*\"([^\"]+)\"\\)", source)) {
                    var key = code.group(1).toLowerCase().replace('_', '-');
                    assertThat(rows).as("%s, %s", service, file.getFileName()).containsKey(key);
                    var cells = rows.get(key).split("\\|");
                    assertThat(cells[2].strip()).as("the status of %s in %s", key, service).isEqualTo(String.valueOf(STATUS.get(code.group(2))));
                    assertThat(cells[4].strip()).as("the text of %s in %s", key, service).startsWith(code.group(3));
                    var from = List.of(cells[3].strip().split(", "));
                    assertThat(from.contains("any") || from.contains(service) || from.contains("services") && !service.equals("gateway"))
                            .as("%s comes from %s", key, service).isTrue();
                    seen.add(key);
                }
            }
        }
        assumeTrue(!seen.isEmpty(), "the services have no codes yet");
        assertThat(seen).as("codes nobody can answer").isEqualTo(rows.keySet());
    }

    /** README.md's tokens against each service's {@code callers:}, and against the config of whoever sends them. */
    @Test
    void theTableOfCallerTokensIsWhatTheServicesExpect() throws IOException {
        var listed = new TreeSet<String>();
        all("^\\| `([A-Z_]+_TOKEN)` \\| ([a-z-]+) \\|", section("README.md", "## Caller tokens")).forEach(m -> listed.add(m.group(2) + " " + m.group(1)));
        var expected = new TreeSet<String>();
        for (var service : SERVICES) {
            if (config(service).get("callers") instanceof Map<?, ?> callers) {
                callers.values().forEach(token -> expected.add(service + " " + token.toString().replaceAll("[${}]", "")));
            }
        }
        assertThat(listed).hasSize(8).isEqualTo(expected);
        for (var token : listed) {
            var name = token.split(" ")[1];
            if (!name.equals("STORAGE_EVENTS_TOKEN")) {
                var caller = name.substring(0, name.indexOf("_TO_")).toLowerCase();
                assertThat(Files.readString(yaml(caller.equals("gateway") ? caller : caller + "-service"))).contains("token: ${" + name + "}");
            }
        }
    }

    /** What each service's code lets its callers open is what the table says. */
    @Test
    void theRulesInTheCodeAreTheTables() throws IOException {
        for (var service : SERVICES) {
            var file = sources(service).stream().filter(f -> f.endsWith("CallerRules.java")).findFirst();
            if (file.isEmpty()) {
                assertThat(service).isEqualTo("gateway");
                continue;
            }
            var opens = new TreeSet<String>();
            for (var row : all("^\\| `([A-Z]+)_[A-Z_]*TOKEN` \\| " + service + " \\| (.+) \\|$", section("README.md", "## Caller tokens"))) {
                all("`(/[^`]+)`", row.group(2)).forEach(path -> opens.add(path.group(1) + " " + row.group(1).toLowerCase()));
            }
            assertThat(all("new Rule\\(\"([^\"]+)\", \"([a-z]+)", Files.readString(file.get())).stream().map(m -> m.group(1) + " " + m.group(2)))
                    .as(service).containsExactlyInAnyOrderElementsOf(opens);
        }
    }

    /** The five people, known to the gateway by itself. */
    @Test
    void thePeopleAreTheGateways() throws IOException {
        var switcher = Files.readString(Path.of("../gateway/src/main/java/com/engineeringwithspringboot/showcase/instagram/gateway/PersonSwitcher.java"));
        var people = all("^\\| `([a-z-]+)` \\| [A-Z]", section("README.md", "### The people")).stream().map(m -> m.group(1)).toList();
        assertThat(people).containsExactly("ana", "ben", "cleo", "dan", "the-gallery");
        assertThat(people).allSatisfy(person -> assertThat(switcher).contains("\"" + person + "\""));
    }

    /** Every variable a service can't start without is generated by run.sh, listed in .env.example and handed over by compose. */
    @Test
    void everySecretIsGeneratedAndHandedOver() throws IOException {
        var env = Files.readString(Path.of("../.env.example"));
        var run = Files.readString(Path.of("../run.sh"));
        var generated = Set.of(run.substring(run.indexOf("SECRET_VARS=\"") + 13, run.indexOf("\"\nURLS=")).trim().split("\\s+"));
        var needed = new TreeSet<String>();
        for (var service : SERVICES) {
            needed.addAll(withoutDefault(service));
        }
        all("\\$\\{([A-Z_]+):\\?", Files.readString(Path.of("../compose.yaml"))).forEach(m -> needed.add(m.group(1)));
        assertThat(generated).isEqualTo(needed);
        assertThat(generated).allSatisfy(name -> assertThat(env).contains("\n" + name + "=change-me\n"));

        var services = compose();
        for (var container : CONTAINERS) {
            var environment = (Map<?, ?>) services.get(container).get("environment");
            assertThat(withoutDefault(container.startsWith("feed-") ? "feed-service" : container)).as(container).isNotEmpty()
                    .allSatisfy(name -> assertThat((Object) environment.get(name)).isEqualTo("${" + name + ":?}"));
        }
        for (var container : List.of("gateway", "follow-service")) {
            assertThat(((Map<?, ?>) services.get(container).get("environment")).get("DEMO_PEOPLE")).as(container).hasToString("true");
        }
    }

    @Test
    void everyContainerIsLimitedLocalAndNamedInTheContracts() throws IOException {
        var names = section("README.md", "## Names QA relies on");
        compose().forEach((name, service) -> {
            assertThat(service).as(name).containsKeys("mem_limit", "cpus", "logging");
            assertThat(names).contains("`" + name + "`");
            if (service.get("ports") instanceof List<?> ports) {
                assertThat(ports).as(name).allSatisfy(port -> {
                    assertThat(port.toString()).startsWith("127.0.0.1:311");
                    assertThat(names).as("port of %s", name).contains(port.toString().split(":")[1]);
                });
            }
        });
    }

    /** 31100 to 31104 and 31150 to 31154, in this order, wherever somebody looks for them. */
    @Test
    void portsAreThePlans() throws IOException {
        var gateway = Files.readString(yaml("gateway"));
        var names = section("README.md", "## Names QA relies on");
        for (int i = 0; i < SERVICES.size(); i++) {
            assertThat(Files.readString(yaml(SERVICES.get(i)))).contains("port: ${PORT:" + (31100 + i) + "}", "port: ${MANAGEMENT_PORT:" + (31150 + i) + "}");
            assertThat(names).contains((31100 + i) + " " + SERVICES.get(i));
            if (i > 0) {
                assertThat(gateway).contains("http://localhost:" + (31100 + i) + "}", "http://localhost:" + (31150 + i) + "}");
            }
        }
    }

    /** The queues and their two times, as the services' config has them. */
    @Test
    void queuesAreNamedAlike() throws IOException {
        var queues = (Map<?, ?>) ((Map<?, ?>) config("feed-service").get("feed")).get("queues");
        assertThat(all("^\\| `(feed-[a-z-]+)` \\|", read("events.md")).stream().map(m -> m.group(1)))
                .containsExactly("feed-fanout", "feed-fanout-chunks", "feed-follows", "feed-dead-letters")
                .allSatisfy(queue -> assertThat(queues.containsValue(queue)).as(queue).isTrue());
        assertThat(queues.get("visibility")).hasToString("30s");
        assertThat(queues.get("long-poll")).hasToString("5s");
        assertThat(section("events.md", "## The queues")).contains("| `VisibilityTimeout` | 30 |");
        assertThat(section("events.md", "## The workers")).contains("long polls of 5 s");
        assertThat(Files.readString(yaml("post-service"))).contains("feed-fanout");
        assertThat(Files.readString(yaml("follow-service"))).contains("feed-follows");
    }

    /** Limits that are said in the contracts and set in compose or in a service. */
    @Test
    void limitsAreTheSameEverywhere() throws IOException {
        var gateway = Files.readString(yaml("gateway"));
        assertThat(section("README.md", "## Requests at once")).contains("takes 200 at once", "may hold 45", "Each service takes 100", "16 KB at most", "gives a body 6 s", "12 s");
        assertThat(gateway).contains("API_MAX_CONCURRENT_REQUESTS:200}", "API_MAX_REQUESTS_PER_SERVICE:45}", "max-body-time: 6s", "exchange-timeout: 12s");
        // A body may overrun by one silence; still shorter than the exchange, or a slow sender looks like a slow service.
        assertThat(seconds(gateway, "max-body-time") + seconds(gateway, "connection-timeout")).isLessThan(seconds(gateway, "exchange-timeout"));
        for (var service : SERVICES) {
            assertThat(Files.readString(yaml(service))).as(service).contains("API_MAX_BODY_SIZE:16KB}")
                    .contains(service.equals("gateway") ? ":200}" : "API_MAX_CONCURRENT_REQUESTS:100}");
        }
        var compose = Files.readString(Path.of("../compose.yaml"));
        assertThat(compose).contains("POPULAR_FROM:-50}", "MAX_PHOTO_SIZE:-8MB}", "MAX_VIDEO_SIZE:-200MB}", "MAX_VIDEO_LENGTH:-90s}");
        assertThat(compose).contains("RETRY_PAUSE_MAX:-30s}").containsPattern("PHOTO_SLOTS: \"1\"").containsPattern("VIDEO_SLOTS: \"1\"");
    }

    private static int seconds(String yaml, String setting) {
        var found = java.util.regex.Pattern.compile("(?m)^\\s*" + setting + ": (\\d+)s\\b").matcher(yaml);
        assertThat(found.find()).as(setting).isTrue();
        return Integer.parseInt(found.group(1));
    }

    /** The edge keeps no 404, and tells the page what it did. */
    @Test
    void theEdgeIsAsDescribed() throws IOException {
        var edge = Files.readString(Path.of("../edge/default.conf.template"));
        assertThat(all("proxy_cache_valid\\s+([^;]+);", edge).stream().map(m -> m.group(1))).containsExactly("200 365d");
        assertThat(edge).contains("Timing-Allow-Origin *", "Server-Timing", "X-Cache-Status", "location ~ \"^/media/", "location ~ \"^/halfstop/uploads/");
    }

    private static final Map<String, Integer> STATUS = Map.ofEntries(Map.entry("BAD_REQUEST", 400), Map.entry("UNAUTHORIZED", 401),
            Map.entry("FORBIDDEN", 403), Map.entry("NOT_FOUND", 404), Map.entry("METHOD_NOT_ALLOWED", 405), Map.entry("CONFLICT", 409),
            Map.entry("CONTENT_TOO_LARGE", 413), Map.entry("UNSUPPORTED_MEDIA_TYPE", 415), Map.entry("REQUEST_HEADER_FIELDS_TOO_LARGE", 431),
            Map.entry("INTERNAL_SERVER_ERROR", 500), Map.entry("BAD_GATEWAY", 502), Map.entry("SERVICE_UNAVAILABLE", 503), Map.entry("GATEWAY_TIMEOUT", 504));

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> compose() throws IOException {
        Map<String, Object> compose = new Yaml().load(Files.readString(Path.of("../compose.yaml")));
        return (Map<String, Map<String, Object>>) compose.get("services");
    }

    private static Set<String> withoutDefault(String service) throws IOException {
        var names = new TreeSet<String>();
        all("\\$\\{([A-Z_]+)}", Files.readString(yaml(service))).forEach(m -> names.add(m.group(1)));
        return names;
    }

    private static List<Path> sources(String service) throws IOException {
        var found = new ArrayList<Path>();
        try (var files = Files.walk(Path.of("..", service, "src/main/java"))) {
            files.filter(f -> f.toString().endsWith(".java")).forEach(found::add);
        }
        return found;
    }
}
