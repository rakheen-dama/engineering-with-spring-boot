package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/counting.md, "The mark", as contracts/vectors/counting.json has it. */
class MarksTest {

    static List<Arguments> marks() {
        return Vectors.cases("counting", "marks");
    }

    @ParameterizedTest
    @MethodSource("marks")
    void theMark(JsonNode one) {
        var marks = new Marks();
        Instant mark = null;
        for (var step : one.required("steps")) {
            if (step.has("ask")) {
                assertThat(marks.isOpen(0)).isNotEqualTo(step.required("asked").asBoolean());
                marks.ask(0, Instant.ofEpochMilli(step.required("ask").asLong()), step.required("end").asLong());
            } else {
                var answer = marks.answer(0, step.required("written").asLong());
                mark = answer == null || mark != null && mark.isAfter(answer) ? mark : answer;      // as the shard does it
                assertThat(mark).isEqualTo(step.required("mark").isNull() ? null : Instant.ofEpochMilli(step.required("mark").asLong()));
            }
        }
    }
}
