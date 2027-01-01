package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The API from outside: what it says about itself, and what it refuses and how. */
class ApiTest {

    private static Instance app;
    private static Http http;

    @BeforeAll
    static void start() {
        app = Instance.start(Stores.shared(), "app-1");
        http = new Http(app);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    /**
     * In the image every file has the same date, whatever the build: a browser that is told "not modified" by it keeps the page of
     * the build before, even after a reload. What is in the file decides.
     */
    @Test
    void aFileFromAnotherBuildIsNotTakenForThisOne() throws Exception {
        var page = file("/");
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-cache");
        var script = Pattern.compile("/assets/[^\"]+\\.js").matcher(page.body()).results().findFirst().orElseThrow().group();
        assertThat(file(script).headers().firstValue("Cache-Control")).hasValue("max-age=31536000, public, immutable");

        for (var file : List.of("/", "/favicon.svg", script)) {
            var now = file(file);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = file(file, "If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT");
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/favicon.svg")) {
            var tag = file(file).headers().firstValue("ETag").orElse("none");
            assertThat(file(file, "If-None-Match", tag).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            assertThat(file(file, "If-None-Match", "\"another-build\"").statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
        assertThat(file("/assets/old-file.js").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> file(String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + http.port + path));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void addReadReviewAndChangeThePrice() throws Exception {
        var added = http.post("/api/products", """
                {"sku": "%s", "name": " A trug ", "description": "Carries things.", "price": 24.50, "category": "hand-tools"}"""
                .formatted(UUID.randomUUID()));
        assertThat(added.status()).as(added.http().body()).isEqualTo(201);
        var path = "/api/products/" + added.json().at("/product/id").asLong();

        var first = http.get(path);
        assertThat(first.text("/served/from")).isEqualTo("rebuilt");
        assertThat(first.http().body()).contains("\"price\":24.50", "\"name\":\"A trug\"");
        assertThat(first.text("/facts/0/text")).isEqualTo("Not in the cache (expired, or nobody had asked yet). "
                + "You rebuilt it: 1 query, 2 rows read instead of 0 reviews; 8 copies written");
        assertThat(first.http().headers().firstValue("X-Trace-Id")).isPresent();
        assertThat(first.http().headers().firstValue("Cache-Control")).hasValue("no-store");
        var second = http.get(path);
        assertThat(second.text("/served/from")).isEqualTo("cache");
        assertThat(second.text("/facts/0/text")).matches("From the cache: copy [1-8] of 8, version 1\\. Built by app-1 at "
                + "\\d\\d:\\d\\d:\\d\\d UTC\\. 1 Redis command, 0 queries");

        assertThat(http.get(path + "/reviews/alice").status()).isEqualTo(404);
        var review = http.put(path + "/reviews/alice", "{\"rating\": 4, \"comment\": \"handy\"}");
        assertThat(review.status()).isEqualTo(201);
        assertThat(review.json().at("/showsEverywhere").asBoolean()).isTrue();
        assertThat(review.text("/facts/0/text")).isEqualTo("Review saved as version 2. 8 of 8 copies marked; the next reader rebuilds the page");
        assertThat(http.get(path + "/copies").json().at("/copies").findValuesAsString("holds")).hasSize(8).containsOnly("mark");
        assertThat(http.put(path + "/reviews/alice", "{\"rating\": 4, \"comment\": \"handy\"}").status()).isEqualTo(200);
        assertThat(http.get(path + "/reviews/alice").text("/comment")).isEqualTo("handy");

        assertThat(http.put(path + "/price", "{\"price\": 19}").json().at("/version").asLong()).isEqualTo(4);
        var now = http.get(path);
        assertThat(now.http().body()).contains("\"price\":19.00", "\"reviews\":1", "handy");
        assertThat(now.text("/facts/0/text")).startsWith("Not in the cache (a change had marked it).");
        assertThat(http.get(path + "/check").json().at("/agrees").asBoolean()).isTrue();
        assertThat(http.get(path + "/copies").json().at("/copies").findValuesAsString("holds")).containsOnly("page");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            "price":-1                | price       | must be greater than or equal to 0.01
            "price":1.999             | price       | numeric value out of bounds (<5 digits>.<2 digits> expected)
            "price":100000            | price       | must be less than or equal to 99999.99
            "price":"12"              | price       | must be a number
            "price":null              | price       | must not be null
            "name":" "                | name        | must not be blank
            "name":5                  | name        | must be a string
            "name":"a\\u0000b"        | name        | must not contain a NUL character
            "name":"a\\ud800b"        | name        | must not contain half a character
            "name":"a\\u202eb"        | name        | must not contain characters that turn the text around
            "name":"\\u200b"          | name        | must have something to read in it
            "name":"\\u3164"          | name        | must have something to read in it
            "name":"\\uffa0\\u115f"    | name        | must have something to read in it
            "description":"\\u3164"   | description | must have something to read in it
            "sku":"a b"               | sku         | must be 1 to 40 letters, digits, _ or -
            """)
    void refusesProductsThatMakeNoSense(String wrong, String field, String message) throws Exception {
        var sku = "NO-" + UUID.randomUUID();
        var body = "{\"sku\":\"" + sku + "\",\"name\":\"x\",\"description\":\"x\",\"price\":1,\"category\":\"pots\"," + wrong + "}";
        var answer = http.post("/api/products", body);
        assertThat(answer.status()).as(answer.http().body()).isEqualTo(400);
        assertThat(answer.json().at("/errors").findValuesAsString("field")).contains(field);
        assertThat(answer.json().at("/errors").findValuesAsString("message")).contains(message);
        assertThat(app.shop().jdbc.sql("SELECT count(*) FROM products WHERE sku = ?").param(sku).query(Integer.class).single()).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            alice       | {"rating":6,"comment":""}      | rating
            alice       | {"rating":0,"comment":""}      | rating
            alice       | {"rating":4.5,"comment":""}    | rating
            alice       | {"rating":4}                   | comment
            Alice       | {"rating":4,"comment":""}      | shopper
            a%20b       | {"rating":4,"comment":""}      | shopper
            """)
    void refusesReviewsThatMakeNoSense(String shopper, String body, String field) throws Exception {
        long product = app.shop().product("1.00");
        var answer = http.put("/api/products/" + product + "/reviews/" + shopper, body);
        assertThat(answer.status()).as(answer.http().body()).isEqualTo(400);
        assertThat(answer.text("/errors/0/field")).isEqualTo(field);
        assertThat(app.read(product).page().version()).isEqualTo(1);
    }

    @Test
    void refusesTextThatIsTooLong() throws Exception {
        long product = app.shop().product("1.00");
        assertThat(http.put("/api/products/" + product + "/reviews/alice",
                "{\"rating\":4,\"comment\":\"" + "x".repeat(1_001) + "\"}").status()).isEqualTo(400);
        assertThat(http.put("/api/products/" + product + "/reviews/alice",
                "{\"rating\":4,\"comment\":\"" + "x".repeat(70_000) + "\"}").status()).isEqualTo(413);
    }

    @ParameterizedTest
    @CsvSource({"/api/products/999999999,404", "/api/products/-1,404", "/api/products/abc,400", "/api/products/99999999999999999999,400",
            "/api/products/999999999/check,404", "/api/products?category=nope,404", "/api/products,400",
            "/api/products?category=pots&order=name,400", "/api/products?category=pots&after=x,400", "/api/products?category=pots&limit=101,400",
            "/api/products?category=pots&after=99999.99_999999999999999999,200", "/api/demo-visitors/runs/01a286e1-5406-7b5d-b9a2-35f9c181dcbc,404",
            "/actuator/health,404"})
    void answersOddQuestionsAsWhatTheyAre(String path, int status) throws Exception {
        var answer = http.get(path);
        assertThat(answer.status()).as(answer.http().body()).isEqualTo(status);
    }

    @Test
    void sameSkuTwiceIsAConflict() throws Exception {
        var body = "{\"sku\":\"" + UUID.randomUUID() + "\",\"name\":\"x\",\"description\":\"x\",\"price\":1,\"category\":\"pots\"}";
        assertThat(http.post("/api/products", body).status()).isEqualTo(201);
        var again = http.post("/api/products", body);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.text("/code")).isEqualTo("sku-taken");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/products/../meta", "/api/products/%2e%2e/meta", "/api/products;x=1", "/api/./meta", "/api/products/1%2F2"})
    void refusesPathsThatAreNotPlain(String path) throws Exception {
        assertThat(http.raw(path)).startsWith("HTTP/1.1 400").containsIgnoringCase("content-type: application/problem+json");
    }

    @Test
    void describesItself() throws Exception {
        assertThat(http.get("/api/system/health").http().body()).isEqualTo(
                "{\"status\":\"UP\",\"services\":{\"app\":\"UP\",\"database\":\"UP\",\"cache\":\"UP\"}}");
        assertThat(http.get("/api/docs").json().at("/paths").propertyNames()).contains("/api/products/{id}", "/api/products/{id}/reviews/{shopper}");
    }
}
