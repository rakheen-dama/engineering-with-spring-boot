package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.file;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Every move on a draft in every status: contracts/vectors/drafts.json. */
class MovesTest extends PostTest {

    @Autowired
    private DraftTable drafts;

    static Stream<Arguments> cases() {
        return Contract.vectors("drafts").valueStream().map(c -> Arguments.of(c.required("move").asString(), c.required("status").asString(),
                c.required("answer").asInt(), c.required("code").asString(null), c.required("becomes").asString()));
    }

    @ParameterizedTest(name = "{0} on {1}")
    @MethodSource("cases")
    void move(String move, String status, int answer, String code, String becomes) {
        var key = Person.newKey();
        var draft = in(Status.of(status), key);
        var reply = switch (move) {
            case "announce-again" -> ben.announce(key, file("photo", "A caption", 1000));
            case "finish" -> ben.finish(draft);
            case "discard" -> ben.discard(draft);
            case "addresses" -> ben.addresses(draft, Person.FINGERPRINT, 1);
            case "start" -> ben.start(draft, "run-2");
            case "ready" -> ben.ready(draft);
            case "refuse" -> ben.refused(draft, "damaged");
            default -> throw new IllegalArgumentException(move);
        };
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(answer);
        if (code != null) {
            isProblem(reply, answer, code);
        } else if (move.equals("start")) {
            assertThat(reply.body().required("start").asBoolean()).isEqualTo(becomes.equals("processing"));
        }
        assertThat(status(draft)).isEqualTo(becomes);
        assertThat(posts(ben)).hasSize(becomes.equals("posted") ? 1 : 0);
    }

    /** As the service itself brings it there. */
    private String in(Status status, String key) {
        var id = DraftId.of(ben.id(), key);
        if (status == Status.OPENING) {
            drafts.announce(id, ben.id(), Kind.PHOTO, "A caption", 1000, Person.FINGERPRINT);
            return id;
        }
        assertThat(ben.announce(key, file("photo", "A caption", 1000)).status()).isEqualTo(201);
        ben.send(id, 1, 1000);
        Api.Reply last = switch (status) {
            case DISCARDED -> ben.discard(id);
            case UPLOADING, FINISHING -> null;
            default -> ben.finish(id);
        };
        if (status == Status.FINISHING) {
            drafts.finishing(id);
        }
        if (status == Status.PROCESSING || status == Status.POSTED || status == Status.REFUSED) {
            last = ben.start(id, "run-1");
        }
        if (status == Status.POSTED) {
            last = ben.ready(id);
        } else if (status == Status.REFUSED) {
            last = ben.refused(id, "too-long");
        }
        assertThat(last == null || last.status() < 300).isTrue();
        assertThat(status(id)).isEqualTo(status.key());
        return id;
    }
}
