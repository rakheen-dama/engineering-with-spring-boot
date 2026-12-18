package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Headers that mean something to storage, sent by hand with a signed part address: the signature covers only the host, so it
 * doesn't stop them. {@code x-amz-copy-source} would have storage read somebody else's file with video-service's key.
 */
class UploadDoorTest extends WholeTest {

    private static final int BYTES = 1000;

    private Maker tomas;

    @BeforeEach
    void emptyBench() {
        tomas = new Maker("tomas", api);
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
    }

    @Test
    void nobodyCopiesSomebodyElsesFileIntoTheirUpload() {
        var mara = new Maker("mara", api);
        var hers = mara.open(BYTES);
        mara.send(hers, 1, BYTES);
        assertThat(mara.finish(hers).status()).isEqualTo(202);
        var his = tomas.open(BYTES);

        var answer = put(tomas.address(his, 1), 0, "x-amz-copy-source", "/clips/uploads/" + hers);

        assertThat(tomas.state(his).numbers("stored")).as("storage has nothing of it (the door said %s)", answer.statusCode()).isEmpty();
        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("Access-Control-Allow-Origin")).hasValue("*");
    }

    /** The door doesn't pass on what it wasn't told about, so storage sees the bytes and nothing else. */
    @ParameterizedTest
    @CsvSource({"x-amz-copy-source-range, bytes=0-9", "x-amz-server-side-encryption-customer-algorithm, AES256", "x-amz-acl, public-read",
            "x-amz-security-token, made-up", "x-amz-content-sha256, 00", "Authorization, AWS4-HMAC-SHA256 made-up", "Range, bytes=0-9"})
    void otherHeadersChangeNothing(String name, String value) {
        var clip = tomas.open(BYTES);

        var answer = put(tomas.address(clip, 1), BYTES, name, value);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(tomas.state(clip).numbers("stored")).containsExactly(1);
    }

    private static HttpResponse<String> put(String address, int bytes, String name, String value) {
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(30)).header(name, value)
                    .PUT(BodyPublishers.ofByteArray(new byte[bytes])).build(), BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
