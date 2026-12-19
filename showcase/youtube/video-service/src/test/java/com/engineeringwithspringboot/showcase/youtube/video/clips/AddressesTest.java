package com.engineeringwithspringboot.showcase.youtube.video.clips;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.VideoProperties;
import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Gap 8: the addresses are the ones that contracts/vectors/watching.json has and the edge accepts. */
class AddressesTest {

    @Test
    void signedAsTheEdgeExpects() {
        var vectors = Contract.vectors("watching");
        var clip = UUID.fromString(vectors.required("clip").asString());
        var addresses = new Addresses(new VideoProperties(null, null,
                new VideoProperties.Watch(URI.create("http://localhost:31140/"), vectors.required("secret").asString())));
        int signed = 0;
        for (var v : vectors.required("cases")) {
            if (v.has("expires")) {
                var path = v.required("path").asString();
                var file = path.substring(path.indexOf(clip.toString()) + 37);
                assertThat(addresses.of(clip, file, Instant.ofEpochSecond(v.required("expires").asLong())))
                        .as(v.required("name").asString()).isEqualTo("http://localhost:31140" + path);
                signed++;
            }
        }
        assertThat(signed).isEqualTo(3);
    }
}
