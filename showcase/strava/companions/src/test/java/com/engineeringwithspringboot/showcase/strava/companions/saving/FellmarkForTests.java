package com.engineeringwithspringboot.showcase.strava.companions.saving;

import com.engineeringwithspringboot.showcase.strava.companions.CompanionsProperties;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

public final class FellmarkForTests {

    private FellmarkForTests() {
    }

    public static Fellmark at(CompanionsProperties properties) {
        return new Fellmark(RestClient.builder(), JsonMapper.shared(), properties);
    }
}
