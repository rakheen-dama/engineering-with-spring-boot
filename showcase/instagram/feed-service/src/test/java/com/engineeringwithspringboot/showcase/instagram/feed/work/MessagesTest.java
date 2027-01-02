package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** We take a message for readable exactly when its schema does. */
class MessagesTest {

    interface Reading {

        void read(String body) throws Unreadable;
    }

    static Stream<Arguments> messages() {
        var post = Contracts.read("examples/post-created.json");
        var chunk = Contracts.read("examples/fanout-chunk.json");
        var followed = Contracts.read("examples/followed.json");
        var second = Contracts.read("examples/second-look.json");
        var many = "\"ana\"" + ", \"cleo\"".repeat(500);
        return Stream.of(
                of("post-created", Messages::newPost, List.of(post, post.replace("{", "{\"later\": {\"a\": 1}, "), post.replace("-7", "-4"), post.replace("\"ben\"", "\"Ben\""),
                        post.replace("\"ben\"", "7"), post.replace("postId", "id"), "[]", "3", "null", "\"text\"", "{}")),
                of("fanout-chunk", Messages::chunk, List.of(chunk, chunk.replace("\"part\": 0", "\"part\": 7"), chunk.replace("\"part\": 0", "\"part\": -1"),
                        chunk.replace("\"part\": 0", "\"part\": \"0\""), chunk.replace("\"part\": 0", "\"part\": 0.5"), chunk.replaceAll("(?s)\\[.*]", "[]"),
                        chunk.replaceAll("(?s)\\[.*]", "[" + many + "]"), chunk.replaceAll("(?s)\\[.*]", "[1]"), chunk.replaceAll("(?s)\\[.*]", "\"ana\""),
                        chunk.replace("followerIds", "followers"), "{}")),
                of("follow-changed", Messages::followChange, List.of(followed, Contracts.read("examples/unfollowed.json"), second, second.replace("\"unfollowed\"", "\"followed\""),
                        second.replace("true", "false"), second.replace("true", "\"yes\""), second.replace("true", "null"), followed.replace("\"followed\"", "\"blocked\""),
                        followed.replace("\"dan\"", "\"\""), followed.replace("authorId", "followeeId"), "{}")));
    }

    private static Arguments of(String schema, Reading reading, List<String> bodies) {
        return Arguments.argumentSet(schema, schema, reading, bodies);
    }

    @ParameterizedTest
    @MethodSource("messages")
    void asTheSchemaSays(String schema, Reading reading, List<String> bodies) {
        for (var body : bodies) {
            boolean fits = Contracts.message(schema, body).isEmpty();
            var read = assertThatCode(() -> reading.read(body)).as(body);
            if (fits) {
                read.doesNotThrowAnyException();
            } else {
                read.isInstanceOfSatisfying(Unreadable.class, e -> assertThat(e.reason()).isEqualTo("not-the-schema"));
            }
        }
        for (var body : List.of("", " ", "{", "{} {}", "ana")) {
            assertThatCode(() -> reading.read(body)).as(body).isInstanceOfSatisfying(Unreadable.class, e -> assertThat(e.reason()).isEqualTo("not-json"));
        }
    }

    @Test
    void whatWeWriteFitsAndComesBack() throws Unreadable {
        var chunk = Messages.chunk(Contracts.read("examples/fanout-chunk.json"));
        assertThat(Contracts.message("fanout-chunk", Messages.write(chunk))).isEmpty();
        assertThat(Messages.chunk(Messages.write(chunk))).isEqualTo(chunk);
        for (var example : List.of("followed", "unfollowed", "second-look")) {
            var change = Messages.followChange(Contracts.read("examples/" + example + ".json"));
            assertThat(Contracts.json("examples/" + example + ".json").toString()).isEqualTo(Messages.write(change));
        }
    }
}
