package com.engineeringwithspringboot.apigateway;

import com.engineeringwithspringboot.apigateway.backend.Backend;
import com.engineeringwithspringboot.apigateway.backend.Backends;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Base of every contract: a client for this strategy, and the backends, emptied before each test. */
@ApiGatewayIntegrationTest
public abstract class GatewayContractTest {

    @Autowired protected Backends backends;
    @LocalServerPort protected int port;

    protected abstract String strategy();

    protected GatewayClient gateway() {
        return new GatewayClient(URI.create("http://127.0.0.1:" + port), strategy());
    }

    protected Backend backend(String name) {
        return backends.get(name);
    }

    @BeforeEach
    void emptyBackends() {
        backends.resetAll();
    }
}
