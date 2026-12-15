package com.engineeringwithspringboot.webhooks.systemtests.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Something on the provider's own network that must never be reached from a customer's URL: here, a stand-in for
 * the cloud metadata service, answering every request with credentials. It counts the requests it gets.
 */
public final class InternalService implements AutoCloseable {

    public static final String SECRET = "internal-credentials-7f3a";

    private final HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    public InternalService() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            var body = ("{\"AccessKeyId\":\"" + SECRET + "\"}").getBytes(UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public int requests() {
        return requests.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
