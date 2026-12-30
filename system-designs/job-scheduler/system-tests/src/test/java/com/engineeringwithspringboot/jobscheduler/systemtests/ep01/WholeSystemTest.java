package com.engineeringwithspringboot.jobscheduler.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Infra;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** Episode 1: the finished system, end to end, through the gateway; and its borders. */
class WholeSystemTest extends SystemTest {

    @Test
    void aJobRunsAtOnce() {
        api.now("ada", "send-email", "at once");
        eventually("the run", () -> api.status("ada"), "DONE");
        assertThat(calls("at once")).hasSize(1);
        assertThat(calls("at once").getFirst().userId()).isEqualTo("ada");
    }

    /** SQS takes most of Unicode, not all. */
    @Test
    void parametersArriveAsTheyWere() {
        var text = "Gr\u00fc\u00dfe \ud83d\ude00 \uffff";
        api.now("hal", "send-email", text);
        eventually("the run", () -> api.status("hal"), "DONE");
        assertThat(calls(text)).hasSize(1);
    }

    @Test
    void aJobRunsLaterAndNotBefore() {
        api.at("bob", "pay-out", "later", Instant.now().plusSeconds(3));
        assertThat(api.status("bob")).isIn("PENDING", "SENT");
        eventually("the run", () -> api.status("bob"), "DONE");
        assertThat(calls("later")).singleElement()
                .satisfies(call -> assertThat(call.late()).isGreaterThanOrEqualTo(Duration.ZERO));
    }

    @Test
    void aJobRunsAgainAndAgain() {
        api.cron("cleo", "send-email", "every second", "* * * * * *", "Europe/Berlin");
        within(Duration.ofSeconds(20), "five runs done",
                () -> api.runs("cleo").stream().filter(run -> run.status().equals("DONE")).count() >= 5, true);
        var done = api.runs("cleo").stream().filter(run -> run.status().equals("DONE")).map(run -> run.due()).toList();
        for (int i = 1; i < 5; i++) {
            assertThat(Duration.between(done.get(i), done.get(i - 1))).isEqualTo(Duration.ofSeconds(1));
        }
    }

    @Test
    void theRunsWaitForAWorker() {
        system.stop(Node.WORKER);
        api.now("dan", "send-email", "nobody there");
        assertThat(api.status("dan")).isIn("PENDING", "SENT");
        system.start(Node.WORKER);
        eventually("the run", () -> api.status("dan"), "DONE");
    }

    @Test
    void whatIsNotAJobIsRefused() {
        for (Map<String, String> job : List.of(Map.<String, String>of(), Map.of("task", "make-coffee"),
                Map.of("task", "send-email", "cron", "every day"), Map.of("task", "send-email", "cron", "0 0 30 2 *"),
                Map.of("task", "send-email", "cron", "0 10 * * *", "zone", "Berlin"),
                Map.of("task", "send-email", "cron", "@daily"), Map.of("task", "send-email", "parameters", "text"),
                Map.of("task", "send-email", "at", "2020-01-01T00:00:00Z"),
                Map.of("task", "send-email", "cron", "0 10 * * *", "overlap", "maybe"),
                Map.of("task", "send-email", "overlap", "skip"), Map.of("task", "send-email", "windowMinutes", "5"),
                Map.of("task", "send-email", "cron", "0 10 * * *", "windowMinutes", "1441"),
                Map.of("task", "send-email", "at", "+1000000000-01-01T00:00:00Z"),
                Map.of("task", "send-email", "zone", "Europe/Berlin"),
                Map.of("task", "send-email", "at", "2036-01-01T00:00:00Z", "cron", "0 10 * * *"))) {
            assertThat(api.tryCreate("eve", job).status()).as("%s", job).isEqualTo(400);
        }
        var tooLarge = Map.of("task", "send-email", "parameters", Map.of("text", "x".repeat(9_000)));
        assertThat(api.tryCreate("eve", tooLarge).status()).isEqualTo(413);
        assertThat(api.runs("eve")).isEmpty();
    }

    @Test
    void nobodySeesOthersJobsOrTheInside() {
        var job = api.at("fay", "send-email", "private", Instant.now().plusSeconds(3_600));
        assertThat(api.call(HttpMethod.GET, "fay", "/v1/jobs/" + job, null).status()).isEqualTo(200);
        assertThat(api.call(HttpMethod.GET, "gus", "/v1/jobs/" + job, null).status()).isEqualTo(404);
        assertThat(api.runs("gus")).isEmpty();
        // The outside world's buttons and the services' own pages are not on the edge.
        for (var path : List.of("/calls", "/tasks/send-email", "/v1/jobs/x/../../../actuator/metrics", "/v1/watchers")) {
            assertThat(api.call(HttpMethod.GET, "gus", path, null).status()).as(path).isEqualTo(404);
        }
    }

    /** DynamoDB Local shows each access key its own tables: neither service can read what the other owns. */
    @Test
    void eachServiceHasItsOwnTables() {
        assertThat(tables(Service.SCHEDULE)).containsExactlyInAnyOrder("jobs", "runs", "watcher-shards");
        assertThat(tables(Service.WORKER)).containsExactlyInAnyOrder("done-runs", "job-locks");
    }

    private List<String> tables(Service service) {
        try (var dynamoDb = DynamoDbClient.builder().endpointOverride(Infra.dynamoDb()).region(Region.EU_WEST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(system.accessKey(service), "tests"))).build()) {
            return dynamoDb.listTables().tableNames();
        }
    }
}
