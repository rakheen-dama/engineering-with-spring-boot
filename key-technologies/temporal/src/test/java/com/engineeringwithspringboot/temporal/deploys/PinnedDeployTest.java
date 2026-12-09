package com.engineeringwithspringboot.temporal.deploys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PinnedDeployTest extends DeployContractTest {

    @Autowired Deployments deployments;

    @Override
    String strategy() {
        return "pinned-deploy";
    }

    /** What Temporal reports about each version: who runs where, and when release 1 can be switched off. */
    @Test
    void releaseOneDrainsOnceItsLastPinnedOrderFinishes() {
        var inFlight = UUID.randomUUID().toString();
        var oldId = release.startOrder(inFlight);
        await().atMost(Duration.ofSeconds(20)).until(() -> steps(inFlight).contains("reserve"));
        release.deploy();
        var newId = release.startOrder(UUID.randomUUID().toString());

        await().atMost(Duration.ofSeconds(20)).until(() -> versionOf(newId).equals("PINNED v2"));
        assertThat(versionOf(oldId)).isEqualTo("PINNED v1");
        await().atMost(Duration.ofSeconds(30)).until(() -> drainage("v1").equals("DRAINING"));

        release.dispatched(inFlight);
        await().atMost(Duration.ofSeconds(30)).until(() -> finished(oldId));
        await().atMost(Duration.ofSeconds(60)).until(() -> drainage("v1").equals("DRAINED"));
    }

    private String versionOf(String workflowId) {
        var versioning = reports.describe(workflowId).getWorkflowExecutionInfo().getVersioningInfo();
        return versioning.getBehavior().name().replace("VERSIONING_BEHAVIOR_", "") + " " + versioning.getDeploymentVersion().getBuildId();
    }

    private String drainage(String buildId) {
        var pinned = (PinnedRelease) release;
        return deployments.describe(pinned.deploymentName()).orElseThrow().getVersionSummariesList().stream()
                .filter(v -> v.getDeploymentVersion().getBuildId().equals(buildId))
                .map(v -> v.getDrainageStatus().name().replace("VERSION_DRAINAGE_STATUS_", ""))
                .findFirst().orElse("UNKNOWN");
    }

}
