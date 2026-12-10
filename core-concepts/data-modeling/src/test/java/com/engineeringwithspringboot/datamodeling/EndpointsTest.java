package com.engineeringwithspringboot.datamodeling;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.boot.test.web.server.LocalServerPort;

/** The demo endpoints answer bad requests with the right status and a message a person can act on. */
@DataModelingTest
class EndpointsTest {

    record Response(int status, String body) {
    }

    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;

    final HttpClient http = HttpClient.newHttpClient();

    @Test
    void anUnknownStrategyListsTheKnownOnes() {
        var response = post("/keys/change-email?strategy=nope&from=a@example.com&to=b@example.com", null);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).contains("email-key", "surrogate-key");
    }

    @Test
    void aLimitOutsideOneToAHundredIsClamped() {
        var response = get("/indexes/sellers/42/listings?strategy=seller-id-created-at&limit=-1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("\"sellerId\":42");
    }

    @Test
    void aSeedCountAboveTheCapIsRefusedBeforeAnythingIsWritten() {
        String title = "Huge-" + UUID.randomUUID();
        assertThat(post("/documents/listings?strategy=embedded&title=" + title + "&reviews=50000000", null).status()).isEqualTo(400);
        assertThat(jdbc.sql("SELECT count(*) FROM embedded.listings WHERE title = ?").param(title).query(Long.class).single())
                .as("listings left behind by the refused request").isZero();
        assertThat(post("/keys/users?strategy=surrogate-key&email=x@example.com&listings=50000000", null).status()).isEqualTo(400);
        assertThat(post("/copies/sellers?strategy=normalized&name=X&listings=50000000", null).status()).isEqualTo(400);
    }

    @Test
    void aRefusedListingSaysWhyWithoutTheDatabasesWords() {
        var user = post("/integrity/users?strategy=db-constraints&name=Seller", null).body().replaceAll("\\D", "");

        var negative = post("/integrity/listings?strategy=db-constraints&sellerId=" + user + "&title=Free&priceCents=-1", null);
        var ghost = post("/integrity/listings?strategy=db-constraints&sellerId=-1&title=Ghost&priceCents=900", null);

        assertThat(negative.status()).isEqualTo(422);
        assertThat(negative.body()).contains("price must be positive").doesNotContain("Failing row", "constraint");
        assertThat(ghost.status()).isEqualTo(422);
        assertThat(ghost.body()).contains("no seller -1").doesNotContain("violates");
    }

    @Test
    void thingsThatDoNotExistAreNotFound() {
        assertThat(get("/snapshots/orders/-1?strategy=live-price").status()).isEqualTo(404);
        assertThat(post("/snapshots/orders?strategy=snapshot-price&productId=-1&quantity=2", null).status()).isEqualTo(404);
        assertThat(post("/documents/listings/-1/reviews?strategy=embedded", "{\"author\":\"bo\",\"rating\":5,\"body\":\"Hi\"}")
                .status()).isEqualTo(404);
    }

    @Test
    void aQuantityBelowOneIsABadRequestNotAMissingProduct() {
        for (var strategy : new String[]{"live-price", "snapshot-price"}) {
            var product = post("/snapshots/products?strategy=" + strategy + "&name=Lamp&priceCents=2500", null).body().replaceAll("\\D", "");

            assertThat(post("/snapshots/orders?strategy=" + strategy + "&productId=" + product + "&quantity=0", null).status())
                    .as(strategy).isEqualTo(400);
        }
    }

    @Test
    void aReviewWithoutAnAuthorOrBodyIsABadRequest() {
        for (var strategy : new String[]{"embedded", "referenced"}) {
            var listing = post("/documents/listings?strategy=" + strategy + "&title=Chair&reviews=0", null).body().replaceAll("\\D", "");

            assertThat(post("/documents/listings/" + listing + "/reviews?strategy=" + strategy,
                    "{\"author\":null,\"rating\":5,\"body\":\"Hi\"}").status()).as(strategy).isEqualTo(400);
            assertThat(post("/documents/listings/" + listing + "/reviews?strategy=" + strategy,
                    "{\"author\":\"bo\",\"rating\":5}").status()).as(strategy).isEqualTo(400);
        }
    }

    @Test
    void renamingASellerThatDoesNotExistIsNotFound() {
        for (var strategy : new String[]{"copied-name", "normalized"}) {
            assertThat(put("/copies/sellers/-1/name?strategy=" + strategy + "&name=Nobody").status()).as(strategy).isEqualTo(404);
        }
    }

    @Test
    void aRatingOutsideOneToFiveIsABadRequest() {
        var listing = post("/documents/listings?strategy=embedded&title=Chair&reviews=0", null).body().replaceAll("\\D", "");

        var response = post("/documents/listings/" + listing + "/reviews?strategy=embedded",
                "{\"author\":\"bo\",\"rating\":9,\"body\":\"Hi\"}");

        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void anEmailThatIsTakenIsAConflict() {
        String email = "taken-" + UUID.randomUUID() + "@example.com";
        assertThat(post("/keys/users?strategy=surrogate-key&listings=0&reviews=0&email=" + email, null).status()).isEqualTo(200);

        assertThat(post("/keys/users?strategy=surrogate-key&listings=0&reviews=0&email=" + email, null).status()).isEqualTo(409);
    }

    private Response get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    private Response put(String path) {
        return send(HttpRequest.newBuilder(uri(path)).PUT(HttpRequest.BodyPublishers.noBody()).build());
    }

    private Response post(String path, String json) {
        var request = HttpRequest.newBuilder(uri(path));
        if (json == null) request.POST(HttpRequest.BodyPublishers.noBody());
        else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        return send(request.build());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private Response send(HttpRequest request) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
