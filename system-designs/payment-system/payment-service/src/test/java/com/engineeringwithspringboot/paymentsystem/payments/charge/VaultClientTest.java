package com.engineeringwithspringboot.paymentsystem.payments.charge;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Whatever card-vault answers, a charge gets an outcome to record: an error whose body isn't the vault's JSON (a proxy's
 * plain-text 502, say) is classified by its status, not thrown out of the charge.
 */
class VaultClientTest {

    private HttpServer vault;

    @AfterEach
    void stop() {
        vault.stop(0);
    }

    private VaultClient vaultAnswering(int status, String contentType, String body) throws Exception {
        vault = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        vault.createContext("/", exchange -> {
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        vault.start();
        var url = URI.create("http://127.0.0.1:" + vault.getAddress().getPort());
        var properties = new PaymentsProperties(null, null, null, null, null,
                new PaymentsProperties.Vault(url, Duration.ofSeconds(2)), null, null, null, "key");
        return new VaultClient(RestClient.builder(), properties);
    }

    private static Transaction pending() {
        var now = Instant.now();
        return new Transaction("tx_1", "pi_1", "m_1", "charge", 100, "usd", Transaction.PENDING, null, null, null,
                null, null, null, now, now);
    }

    @Test
    void aPlainText502IsAnUnknownOutcome() throws Exception {
        var client = vaultAnswering(502, "text/plain", "Bad Gateway");

        var outcome = client.authorize(pending(), new PaymentMethod.Token("tok_1"));

        assertThat(outcome).isInstanceOf(Outcome.NoAnswer.class);
    }

    @Test
    void aPlainText400IsAFailure() throws Exception {
        var client = vaultAnswering(400, "text/html", "<html>bad request</html>");

        var outcome = client.authorize(pending(), new PaymentMethod.Token("tok_1"));

        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
    }
}
