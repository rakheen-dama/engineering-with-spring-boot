package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * S3 itself, where it isn't like RustFS: whoever may not list a prefix is told "forbidden" about a file there that doesn't exist.
 * This service may list work/ and media/, not uploads/.
 */
class BucketTest {

    private static final String NOTHING = "<ListBucketResult><Name>halfstop</Name><KeyCount>0</KeyCount><IsTruncated>false</IsTruncated></ListBucketResult>";
    private static final String DENIED = "<Error><Code>AccessDenied</Code><Message>Access Denied</Message></Error>";

    @TempDir
    Path folder;

    private HttpServer s3;
    private Bucket bucket;
    private volatile boolean keyIsGood = true;
    private volatile int aboutTheFile = 403;

    @BeforeEach
    void start() throws IOException {
        s3 = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s3.createContext("/", exchange -> {
            try (exchange) {
                var query = exchange.getRequestURI().getQuery();
                boolean listing = query != null && query.contains("list-type=2") && query.contains("prefix=work/");
                int status = listing ? keyIsGood ? 200 : 403 : aboutTheFile;
                var body = (status == 200 ? NOTHING : DENIED).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/xml");
                boolean head = exchange.getRequestMethod().equals("HEAD");
                exchange.sendResponseHeaders(status, head ? -1 : body.length);
                if (!head) {
                    exchange.getResponseBody().write(body);
                }
            }
        });
        s3.start();
        bucket = new Bucket(new ProcessingProperties(null, new ProcessingProperties.Storage(
                URI.create("http://127.0.0.1:" + s3.getAddress().getPort()), "us-east-1", "halfstop", "processing-service", "secret"),
                null, null, null, null));
    }

    @AfterEach
    void stop() {
        bucket.close();
        s3.stop(0);
    }

    private void fetch() {
        bucket.download("uploads/68b01820-e322-8411-a35b-786c75cc72bc", folder.resolve("source"), 1000);
    }

    @Test
    void forbiddenMeansNotThereWhenTheKeyIsGood() {
        assertThatThrownBy(this::fetch).isInstanceOf(OurFault.class).hasMessage("a file isn't in storage any more");
        aboutTheFile = 404;
        assertThatThrownBy(this::fetch).isInstanceOf(OurFault.class).hasMessage("a file isn't in storage any more");
    }

    /** Else a wrong secret would refuse everybody's photos. */
    @Test
    void forbiddenIsAnOutageWhenTheKeyOpensNothing() {
        keyIsGood = false;
        assertThatThrownBy(this::fetch).isInstanceOf(Away.class);
    }

    @Test
    void anErrorIsAnOutage() {
        aboutTheFile = 500;
        assertThatThrownBy(this::fetch).isInstanceOf(Away.class);
    }
}
