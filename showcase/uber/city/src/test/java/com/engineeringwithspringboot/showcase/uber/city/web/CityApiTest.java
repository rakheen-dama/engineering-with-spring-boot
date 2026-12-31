package com.engineeringwithspringboot.showcase.uber.city.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.city.support.CityTest;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.yaml.snakeyaml.Yaml;

/** The city's part of contracts/openapi/public-api.yaml, and its error texts. */
class CityApiTest extends CityTest {

    @Test
    void theSwitchersList() {
        var people = api.get(null, "/api/city/people");
        assertThat(people.status()).isEqualTo(200);
        assertThat(people.body().get("items")).hasSize(7);
        assertThat(people.body().at("/items/0").toString()).isEqualTo("{\"id\":\"ada\",\"name\":\"Ada\",\"role\":\"RIDER\",\"car\":null,\"plate\":null}");
        assertThat(people.body().at("/items/6/role").asString()).isEqualTo("DISPATCHER");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/api/city/drivers | {} | count",
            "/api/city/drivers | {\"count\": 0, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 100} | count",
            "/api/city/drivers | {\"count\": 201, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 100} | count",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 86, \"lng\": 1}, \"radiusMetres\": 100} | around.lat",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 1}, \"radiusMetres\": 100} | around.lng",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 10001} | radiusMetres",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 1, \"silentPercent\": 101} | silentPercent",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 1, \"rideSeconds\": 601} | rideSeconds",
            "/api/city/drivers | {\"count\": 1, \"around\": {\"lat\": 1, \"lng\": 1}, \"radiusMetres\": 1, \"think\": 1} | think",
            "/api/city/concert | {\"riders\": 201, \"at\": {\"lat\": 1, \"lng\": 1}} | riders",
            "/api/city/concert | {\"riders\": 1} | at"})
    void whatIsNotRightIsNamed(String path, String body, String field) {
        var refused = api.post("gwen", path, body);
        isProblem(refused, 400, "invalid-request");
        assertThat(refused.body().get("errors").valueStream().map(error -> error.get("field").asString())).contains(field);
        assertThat(refused.body().toString()).doesNotContain("10001", "601");
    }

    @Test
    void thereAreTwoPartners() {
        isProblem(api.send("PUT", GATEWAY, "gwen", "/api/city/partners/bank", "{\"answering\": false}"), 404, "not-found");
        isProblem(api.send("PUT", GATEWAY, "gwen", "/api/city/partners/maps", "{}"), 400, "invalid-request");
        isProblem(api.send("PUT", GATEWAY, "gwen", "/api/city/people", "{}"), 405, "method-not-allowed");
        isProblem(api.send("GET", GATEWAY, null, "/api/driver/push", null), 400, "invalid-request");
    }

    /** Every operation that the contract gives the city, and nothing of what its partners' side offers. */
    @Test
    void theDocsAreTheContracts() throws IOException {
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        var promised = new TreeSet<String>();
        contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
            if (item instanceof Map<?, ?> operation && "city".equals(operation.get("x-service"))) {
                promised.add(method + " " + path + " " + operation.get("operationId"));
            }
        }));
        var offered = new TreeSet<String>();
        api.get(null, "/v3/api-docs").body().get("paths").properties().forEach(path -> path.getValue().properties()
                .forEach(method -> offered.add(method.getKey() + " " + path.getKey() + " " + method.getValue().get("operationId").asString())));
        assertThat(offered).hasSize(7).isEqualTo(promised);
    }

    @ParameterizedTest
    @EnumSource(Code.class)
    void theErrorTextsAreTheContracts(Code code) throws IOException {
        assertThat(Files.readString(Path.of("../contracts/README.md")).lines()
                .filter(line -> line.startsWith("| `" + code.key() + "` | " + code.status().value() + " |")))
                .singleElement().asString().contains("| " + code.text());
    }
}
