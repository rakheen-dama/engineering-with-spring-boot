package com.engineeringwithspringboot.strava.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** With an outbox a save doesn't even need Kafka: the event waits in the activity's own shard. */
class KafkaDownTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "spring.kafka.bootstrap-servers", "127.0.0.1:1")       // nobody listens there
                .set(Service.ACTIVITY, "spring.kafka.admin.operation-timeout", "1s")
                .set(Service.ACTIVITY, "spring.kafka.admin.properties.default.api.timeout.ms", "1000")
                .set(Service.ACTIVITY, "spring.kafka.admin.properties.request.timeout.ms", "1000");
    }

    @Test
    void aRunIsSavedAndItsEventWaits() throws SQLException {
        api.athlete("ada", "ZA");
        var run = Course.run(1).points(121, EVERY_5_SECONDS, start());
        api.save("ada", "RUN", run, run.getLast().at());

        assertThat(api.feed("ada", "USER", null, 1).activities()).hasSize(1);
        long waiting = 0;
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement();
                 var rs = statement.executeQuery("SELECT count(*) FROM outbox")) {
                rs.next();
                waiting += rs.getLong(1);
            }
        }
        assertThat(waiting).as("events waiting in the outbox").isEqualTo(1);
    }
}
