package com.engineeringwithspringboot.showcase.instagram.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Whoever asks for a large file and doesn't read it holds a place for files, and none of anybody else's. With gateway.yaml's own limits. */
class SlowReadersOfFilesTest extends EdgeTest {

    private static final int READERS = 220;                      // more than all the places for the API
    private static final int PLACES = 10;                        // Swagger UI's, api.max-requests-for-files.swagger-ui

    @Test
    void ofSwaggerUiShutNobodyElseOut() throws IOException {
        for (var large : List.of("/swagger-ui/swagger-ui-bundle.js", sameFileInItsJar())) {
            var readers = new ArrayList<Socket>();
            try {
                for (int i = 0; i < READERS; i++) {
                    readers.add(open(large));
                }
                await().atMost(Duration.ofSeconds(4)).until(() -> readers.stream().allMatch(SlowReadersOfFilesTest::hasHeard));

                for (int i = 0; i < 5; i++) {
                    for (var path : List.of("/", "/drafts", "/assets/test.js", "/api/meta", "/api/system/health", "/api/people", "/api/feed")) {
                        assertThat(get(path, ANA).statusCode()).as(path).isEqualTo(200);
                    }
                }
                var refused = get("/swagger-ui/index.html", null);
                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(refused.body()).contains("\"code\":\"busy\"");
                assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");

                var heard = new ArrayList<String>();
                for (var reader : readers) {
                    heard.add(new String(reader.getInputStream().readNBytes(12), UTF_8));
                }
                assertThat(heard).filteredOn("HTTP/1.1 200"::equals).as(large).hasSize(PLACES);
            } finally {
                for (var reader : readers) {
                    reader.close();
                }
            }
            await().atMost(Duration.ofSeconds(10)).until(() -> get("/swagger-ui/index.html", null).statusCode() == 200);
        }
    }

    /** Spring Boot serves the jars of web libraries too. */
    private static String sameFileInItsJar() throws IOException {
        var address = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:META-INF/resources/webjars/swagger-ui/*/swagger-ui-bundle.js")[0].getURL().toString();
        return address.substring(address.indexOf("/webjars/"));
    }

    private Socket open(String path) throws IOException {
        var reader = new Socket();
        reader.setReceiveBufferSize(4096);
        reader.connect(new InetSocketAddress("127.0.0.1", port));
        reader.setSoTimeout(10_000);
        reader.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: a\r\n\r\n").getBytes(UTF_8));
        return reader;
    }

    private static boolean hasHeard(Socket reader) {
        try {
            return reader.getInputStream().available() > 0;
        } catch (IOException e) {
            return true;
        }
    }
}
