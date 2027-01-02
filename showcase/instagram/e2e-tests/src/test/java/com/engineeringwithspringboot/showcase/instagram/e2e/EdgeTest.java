package com.engineeringwithspringboot.showcase.instagram.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The edge with compose's own files, in front of real storage. What it keeps, everybody gets, for a year. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EdgeTest {

    private static final String PICTURE = "a picture, as far as the edge can tell";

    private final Infra infra = new Infra(1);              // nobody listens for storage's events

    @BeforeAll
    void start() {
        infra.startEdge();
    }

    @AfterAll
    void stop() {
        infra.close();
    }

    /** Storage obeys these, so whoever asked first would decide what all others get. */
    @ParameterizedTest
    @ValueSource(strings = {"response-content-encoding=gzip", "response-content-type=text/html", "partNumber=1",
            "response-cache-control=no-store", "response-content-disposition=attachment", "versionId=another"})
    void whatIsAddedToAnAddressChangesNothingForAnybody(String query) {
        var address = published();
        isThePicture(Caller.at(address + "?" + query), "MISS");
        isThePicture(Caller.at(address), "HIT");
        isThePicture(Caller.at(address + "?" + query), "HIT");
    }

    @Test
    void aFileThatIsntThereYetIsAskedForAgain() {
        var file = UUID.randomUUID() + "/640.webp";
        var address = infra.mediaUrl() + "/media/" + file;
        assertThat(Caller.at(address + "?partNumber=1").statusCode()).isEqualTo(404);
        infra.publish(file, "image/webp", PICTURE);
        isThePicture(Caller.at(address), "MISS");
    }

    private String published() {
        var file = UUID.randomUUID() + "/640.webp";
        infra.publish(file, "image/webp", PICTURE);
        return infra.mediaUrl() + "/media/" + file;
    }

    private static void isThePicture(HttpResponse<byte[]> answer, String cache) {
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(new String(answer.body(), UTF_8)).isEqualTo(PICTURE);
        var headers = answer.headers();
        assertThat(headers.firstValue("Content-Type")).hasValue("image/webp");
        assertThat(headers.firstValue("Content-Encoding")).isEmpty();
        assertThat(headers.firstValue("Content-Disposition")).isEmpty();
        assertThat(headers.firstValue("Cache-Control")).hasValue("public, max-age=31536000, immutable");
        assertThat(headers.firstValue("X-Cache-Status")).hasValue(cache);
    }
}
