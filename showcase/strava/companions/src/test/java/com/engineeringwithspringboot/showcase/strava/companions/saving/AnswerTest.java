package com.engineeringwithspringboot.showcase.strava.companions.saving;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AnswerTest {

    static List<JsonNode> answers() throws Exception {
        return JsonMapper.shared().readTree(Files.readString(Path.of("../contracts/vectors/saving.json"))).at("/answers/cases").valueStream()
                .toList();
    }

    @ParameterizedTest
    @MethodSource("answers")
    void whatAPhoneDoesWithIt(JsonNode vector) {
        assertThat(new Answer(vector.get("status").asInt(), vector).then().name().toLowerCase().replace('_', '-'))
                .isEqualTo(vector.get("then").asString());
    }

    @Test
    void aConflictThatIsNotAboutPointsStopsAndARedirectIsNoAnswer() {
        var conflict = JsonMapper.shared().createObjectNode().put("code", "something-else");
        assertThat(new Answer(409, conflict).then()).isEqualTo(Answer.Then.STOP);
        assertThat(new Answer(409, null).then()).isEqualTo(Answer.Then.AGAIN);
        assertThat(new Answer(302, null).then()).isEqualTo(Answer.Then.AGAIN);
    }
}
