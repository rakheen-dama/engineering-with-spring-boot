package com.engineeringwithspringboot.jobscheduler.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The other half of episode 11: runs that are handed over happen without schedule-service, which hears of it later. */
class ScheduleServiceDownTest extends SystemTest {

    @Test
    void theWorkersGoOnWithoutIt() {
        api.at("ada", "send-email", "meanwhile", Instant.now().plusSeconds(4));
        eventually("handed over", () -> api.status("ada"), "SENT");
        system.stop(Node.SCHEDULE);
        eventually("calls", () -> calls("meanwhile").size(), 1);
        assertThat(api.call(HttpMethod.GET, "ada", "/v1/runs", null).status()).isEqualTo(502);
        system.start(Node.SCHEDULE);
        eventually("the run", () -> api.status("ada"), "DONE");
    }
}
