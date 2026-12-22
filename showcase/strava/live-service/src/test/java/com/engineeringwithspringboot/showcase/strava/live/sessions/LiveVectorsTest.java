package com.engineeringwithspringboot.showcase.strava.live.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.live.support.Contract;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/live.json through the API, step by step. */
class LiveVectorsTest extends LiveTest {

    static Stream<JsonNode> cases() {
        return Contract.vectors("live").required("cases").valueStream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void aPollGetsWhatTheVectorSays(JsonNode vector) {
        var ada = somebody("ada");
        awaitCopied();
        long next = 0;
        int step = 0;
        for (var it : vector.required("steps")) {
            var where = vector.required("name").asString() + ", step " + ++step;
            if (it.has("update")) {
                assertThat(share(ada, it.required("update").toString()).status()).as(where).isEqualTo(204);
            } else if (it.has("forget")) {
                assertThat(redis().commands().del("live:session:" + ada, "live:points:" + ada)).as(where).isEqualTo(2);
            } else {
                var poll = it.required("poll");
                var since = poll.required("since").isString() ? next : poll.required("since").asLong();
                var activity = poll.required("activity").isNull() ? "" : "&activity=" + poll.required("activity").asString();
                var reply = api.get(ada, "/api/athletes/" + ada + "/live?since=" + since + activity);
                Contract.fits("get", "/api/athletes/{athleteId}/live", reply);
                var answer = it.required("answer");
                if (answer.isNull()) {
                    isProblem(reply, 404, "not-live");
                    continue;
                }
                assertThat(reply.status()).as(where).isEqualTo(200);
                for (var field : new String[] {"activityId", "state", "distanceMeters", "movingSeconds"}) {
                    assertThat(reply.body().required(field)).as("%s: %s", where, field).isEqualTo(answer.required(field));
                }
                assertThat(seqs(reply)).as(where)
                        .isEqualTo(answer.required("seqs").valueStream().map(JsonNode::asInt).toList());
                next = reply.body().required("next").asLong();
            }
        }
    }
}
