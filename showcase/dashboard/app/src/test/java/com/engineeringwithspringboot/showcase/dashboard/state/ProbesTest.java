package com.engineeringwithspringboot.showcase.dashboard.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Against output captured from the real tools while webhooks ran locally, then on k3d (trimmed of secrets). */
class ProbesTest {

    private static String fixture(String name) {
        try (var in = ProbesTest.class.getResourceAsStream("/fixtures/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void composeLsTellsRunningProjectsFromStartingOnes() {
        assertThat(Probes.composeLs(fixture("compose-ls.json")))
                .filteredOn(p -> p.name().startsWith("showcase-"))
                .singleElement()
                .satisfies(p -> {
                    assertThat(p.name()).isEqualTo("showcase-webhooks");
                    assertThat(p.running()).isTrue();
                });
        assertThat(Probes.composeLs(fixture("compose-ls-partial.json")).getFirst().running()).isTrue();
        assertThat(Probes.composeLs(fixture("compose-ls-none.json"))).noneMatch(p -> p.name().startsWith("showcase-"));
        assertThat(Probes.composeLs("")).isEmpty();
        assertThat(Probes.composeLs("not json")).allMatch(p -> p.name().isEmpty());
    }

    @Test
    void composePsReadsJsonLines() {
        var containers = Probes.composePs(fixture("compose-ps.jsonl"));
        assertThat(containers).hasSize(8);
        assertThat(containers).filteredOn(c -> c.service().equals("postgres")).singleElement()
                .satisfies(c -> {
                    assertThat(c.state()).isEqualTo("running");
                    assertThat(c.health()).isEqualTo("healthy");
                    assertThat(c.id()).hasSize(12);
                });
    }

    @Test
    void inspectGivesRestartsAndStartTimesByName() {
        var inspected = Probes.inspect(fixture("docker-inspect.json"));
        assertThat(inspected).containsKey("showcase-webhooks-gateway-1");
        var gateway = inspected.get("showcase-webhooks-gateway-1");
        assertThat(gateway.restarts()).isZero();
        assertThat(gateway.startedAt()).isAfter(Instant.parse("2026-12-17T00:00:00Z"));
    }

    @Test
    void statsGiveMemoryInUseAndTheLimit() {
        var stats = Probes.stats(fixture("docker-stats.jsonl"));
        var gateway = stats.get("showcase-webhooks-gateway-1");
        assertThat(gateway.limitBytes()).isEqualTo(384L * 1024 * 1024);
        assertThat(gateway.usedBytes()).isBetween(50L * 1024 * 1024, 384L * 1024 * 1024);
        var node = Probes.stats(fixture("docker-stats-k3d.jsonl")).get("k3d-showcase-server-0");
        assertThat(node.usedBytes()).isGreaterThan(1024L * 1024 * 1024);
    }

    @Test
    void sizesInEveryUnitTheToolsPrint() {
        assertThat(Probes.bytes("211.5MiB")).isEqualTo(Math.round(211.5 * 1024 * 1024));
        assertThat(Probes.bytes("4.838GiB")).isEqualTo(Math.round(4.838 * 1024 * 1024 * 1024));
        assertThat(Probes.bytes("250Mi")).isEqualTo(250L * 1024 * 1024);
        assertThat(Probes.bytes("1Gi")).isEqualTo(1024L * 1024 * 1024);
        assertThat(Probes.bytes("635kB")).isEqualTo(635_000L);
        assertThat(Probes.bytes("0B")).isZero();
        assertThat(Probes.bytes("12m")).isNull();         // CPU millicores, not a size we read
        assertThat(Probes.bytes("--")).isNull();
    }

    @Test
    void helmAndK3d() {
        assertThat(Probes.helmList(fixture("helm-list-app.json")))
                .extracting(Probes.Release::namespace)
                .contains("showcase-webhooks", "cnpg-system", "envoy-gateway-system", "strimzi-system");
        var cluster = Probes.k3dCluster(fixture("k3d-cluster-list.json"), "showcase").orElseThrow();
        assertThat(cluster.running()).isTrue();
        assertThat(Probes.k3dCluster(fixture("k3d-cluster-list.json"), "other")).isEmpty();
        assertThat(Probes.k3dCluster("[{\"name\":\"showcase\",\"serversRunning\":0,\"serversCount\":1}]", "showcase")
                .orElseThrow().running()).isFalse();
    }

    @Test
    void podsAndTheirMemory() {
        var pods = Probes.pods(fixture("kubectl-pods.json"));
        assertThat(pods).hasSize(9);
        assertThat(pods).filteredOn(p -> p.service().equals("delivery-service")).hasSize(2)
                .allSatisfy(p -> {
                    assertThat(p.ready()).isTrue();
                    assertThat(p.phase()).isEqualTo("Running");
                    assertThat(p.limitBytes()).isEqualTo(448L * 1024 * 1024);
                });
        var top = Probes.topPods(fixture("kubectl-top.txt"));
        assertThat(top).hasSize(9).containsEntry("webhooks-pg-1", 220L * 1024 * 1024);
    }

    @Test
    void imageRepositories() {
        assertThat(Probes.images(fixture("docker-images.txt")))
                .contains("showcase-webhooks/gateway", "showcase-webhooks/delivery-service");
    }
}
